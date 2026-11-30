package co.edu.udistrital.acciones.m1identidad.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m1identidad.application.port.out.*;
import co.edu.udistrital.acciones.m1identidad.application.service.UserApplicationService;
import co.edu.udistrital.acciones.m1identidad.application.usecase.RegisterUserUseCase;
import co.edu.udistrital.acciones.m1identidad.domain.User;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.*;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class SessionIdleRedisIntegrationTest {
    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static final String SECRET = "fixture-idle-session-secret-123456789012345678901234567890";
    static LettuceConnectionFactory connection;
    static StringRedisTemplate redis;
    RefreshTokenService sessions;
    JwtService jwt;
    UserApplicationService application;
    MfaService mfa;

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
        sessions = new RefreshTokenService(redis);
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        jwt = new JwtService(properties, null, sessions);
        var users = mock(UserRepositoryPort.class);
        User active = new User();
        active.setEstadoUsuario("ACTIVO");
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(active));
        mfa = mock(MfaService.class);
        application =
                new UserApplicationService(
                        users,
                        mock(RegisterUserUseCase.class),
                        mock(PasswordEncoder.class),
                        jwt,
                        sessions,
                        mfa,
                        mock(CifradoService.class),
                        mock(MfaNotificationPort.class));
    }

    @Test
    void successfulMfaStartsSidBeforeIssuingSignedJwt() {
        when(mfa.verify(7L, "123456")).thenReturn(true);
        var response = application.verifyMfa(7L, "123456");
        assertThat(response.get("verified")).isEqualTo(true);
        String token = (String) response.get("accessToken");
        assertThat(sid(token)).isEqualTo(sessions.sessionId(7L));
        assertThat(redis.getExpire(RefreshTokenService.sessionKey(7L), TimeUnit.SECONDS))
                .isBetween(1790L, 1800L);
        assertThat(jwt.parseUserId(token)).isEqualTo(7L);
    }

    @Test
    void refreshDoesNotExtendIdleButHumanActivityDoes() {
        sessions.store(7L, "refresh-fixture");
        String token = jwt.generateAccessToken(7L);
        redis.expire(RefreshTokenService.sessionKey(7L), Duration.ofSeconds(30));
        String refreshed = application.refresh(7L, "refresh-fixture").orElseThrow();
        assertThat(sid(refreshed)).isEqualTo(sid(token));
        assertThat(redis.getExpire(RefreshTokenService.sessionKey(7L), TimeUnit.SECONDS))
                .isBetween(20L, 30L);
        assertThat(jwt.renewSessionActivity(refreshed)).isTrue();
        assertThat(redis.getExpire(RefreshTokenService.sessionKey(7L), TimeUnit.SECONDS))
                .isBetween(1790L, 1800L);
    }

    @Test
    void expiredIdleCannotBeResurrectedByRefreshOrHeartbeat() {
        sessions.store(7L, "refresh-fixture");
        String token = jwt.generateAccessToken(7L);
        redis.expire(RefreshTokenService.sessionKey(7L), Duration.ZERO);
        assertThat(application.refresh(7L, "refresh-fixture")).isEmpty();
        assertThat(jwt.renewSessionActivity(token)).isFalse();
        assertThatThrownBy(() -> jwt.parseUserId(token))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(redis.hasKey(RefreshTokenService.sessionKey(7L))).isFalse();
    }

    @Test
    void newLoginInvalidatesPreviousSidAndCannotRenewIt() {
        sessions.store(7L, "first");
        String old = jwt.generateAccessToken(7L);
        sessions.store(7L, "second");
        String current = jwt.generateAccessToken(7L);
        assertThat(sid(current)).isNotEqualTo(sid(old));
        assertThat(jwt.renewSessionActivity(old)).isFalse();
        assertThatThrownBy(() -> jwt.parseUserId(old)).isInstanceOf(ResponseStatusException.class);
        assertThat(application.refresh(7L, "first")).isEmpty();
        assertThat(jwt.renewSessionActivity(current)).isTrue();
    }

    @Test
    void incorrectSidNeverRenewsSession() {
        sessions.store(7L, "refresh");
        redis.expire(RefreshTokenService.sessionKey(7L), Duration.ofSeconds(30));
        assertThat(sessions.activity(7L, UUID.randomUUID().toString())).isFalse();
        assertThat(redis.getExpire(RefreshTokenService.sessionKey(7L), TimeUnit.SECONDS))
                .isBetween(20L, 30L);
    }

    @Test
    void concurrentRevokeAndHeartbeatNeverRestoreSession() throws Exception {
        sessions.store(7L, "refresh");
        String sid = sessions.sessionId(7L);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var heartbeat = executor.submit(() -> sessions.activity(7L, sid));
            var revoke = executor.submit(() -> sessions.revoke(7L));
            heartbeat.get();
            revoke.get();
        }
        assertThat(sessions.sessionId(7L)).isNull();
        assertThat(sessions.get(7L)).isNull();
    }

    private String sid(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .get("sid", String.class);
    }
}
