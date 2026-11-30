package co.edu.udistrital.acciones.m1identidad.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m1identidad.application.port.out.MfaNotificationPort;
import co.edu.udistrital.acciones.m1identidad.application.port.out.UserRepositoryPort;
import co.edu.udistrital.acciones.m1identidad.domain.User;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.MfaService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.OrderAuthorizationService;

import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;

class OrderAuthorizationRedisIntegrationTest {
    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static LettuceConnectionFactory connection;
    static StringRedisTemplate redis;
    UserRepositoryPort users;
    MfaNotificationPort notifications;
    OrderAuthorizationService service;
    String digest = "a".repeat(64);

    @BeforeAll
    static void connect() {
        REDIS.start();
        connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        redis = new StringRedisTemplate(connection);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void close() {
        connection.destroy();
        REDIS.stop();
    }

    @BeforeEach
    void setup() {
        try (var channel = connection.getConnection()) {
            channel.serverCommands().flushDb();
        }
        users = mock(UserRepositoryPort.class);
        notifications = mock(MfaNotificationPort.class);
        User active = new User();
        active.setEstadoUsuario("ACTIVO");
        active.setCorreo("fixture@example.test");
        when(users.findById(anyLong())).thenReturn(Optional.of(active));
        JwtProperties properties = new JwtProperties();
        properties.setSecret("fixture-order-otp-secret-123456789012345678901234567890");
        service = new OrderAuthorizationService(redis, users, notifications, properties);
    }

    @Test
    void noReenviaCorreoAlRepetirMismaSolicitudIncluyendoConcurrencia() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.challenge(7, digest));
            var second = executor.submit(() -> service.challenge(7, digest));
            assertThat(first.get().challengeId()).isEqualTo(second.get().challengeId());
        }
        verify(notifications, times(1))
                .codigoOperacionSolicitado(eq(7L), anyString(), anyString(), any());
    }

    @Test
    void aprobacionSoloSirveParaMismaOperacionYUsuarioYPermiteReintentoIdempotente() {
        var challenge = service.challenge(7, digest);
        String code = code();
        assertThat(service.consume(8, challenge.challengeId(), digest, code)).isFalse();
        assertThat(service.consume(7, challenge.challengeId(), "b".repeat(64), code)).isFalse();
        assertThat(service.consume(7, challenge.challengeId(), digest, wrong(code))).isFalse();
        assertThat(service.consume(7, challenge.challengeId(), digest, code)).isTrue();
        assertThat(service.consume(7, challenge.challengeId(), digest, code)).isTrue();
        assertThat(service.consume(7, challenge.challengeId(), "b".repeat(64), code)).isFalse();
        assertThat(redis.hasKey("order-authorization:{7}:challenge:" + challenge.challengeId()))
                .isFalse();
        assertThat(
                        redis.opsForValue()
                                .get("order-authorization:{7}:approved:" + challenge.challengeId()))
                .doesNotContain(code);
    }

    @Test
    void quintoFalloBloqueaSinAceptarCodigoCorrectoDespues() {
        var challenge = service.challenge(7, digest);
        String code = code();
        for (int n = 0; n < 4; n++)
            assertThat(service.consume(7, challenge.challengeId(), digest, wrong(code))).isFalse();
        assertThatThrownBy(() -> service.consume(7, challenge.challengeId(), digest, wrong(code)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(429));
        assertThatThrownBy(() -> service.consume(7, challenge.challengeId(), digest, code))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.challenge(7, digest))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void caducaYEsIndependienteDeOtpLogin() {
        var challenge = service.challenge(7, digest);
        String code = code();
        var login = new MfaService(redis);
        String loginCode = login.generateAndStore(7L);
        assertThat(login.verify(7L, loginCode)).isTrue();
        assertThat(service.consume(7, challenge.challengeId(), digest, code)).isTrue();
        redis.expire("order-authorization:{7}:approved:" + challenge.challengeId(), Duration.ZERO);
        assertThat(service.consume(7, challenge.challengeId(), digest, code)).isFalse();
    }

    @Test
    void cuentaBloqueadaNoPuedeSolicitarNiConfirmar() {
        var challenge = service.challenge(7, digest);
        String code = code();
        User blocked = new User();
        blocked.setEstadoUsuario("BLOQUEADO");
        when(users.findById(7L)).thenReturn(Optional.of(blocked));
        assertThatThrownBy(() -> service.consume(7, challenge.challengeId(), digest, code))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.challenge(7, digest))
                .isInstanceOf(ResponseStatusException.class);
    }

    private String code() {
        ArgumentCaptor<String> capture = ArgumentCaptor.forClass(String.class);
        verify(notifications)
                .codigoOperacionSolicitado(eq(7L), anyString(), capture.capture(), any());
        return capture.getValue();
    }

    private String wrong(String code) {
        return "000000".equals(code) ? "111111" : "000000";
    }
}
