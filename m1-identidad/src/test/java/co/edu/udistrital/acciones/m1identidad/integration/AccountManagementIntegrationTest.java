package co.edu.udistrital.acciones.m1identidad.integration;

import co.edu.udistrital.acciones.m1identidad.Application;
import co.edu.udistrital.acciones.m1identidad.application.dto.RegisterUserRequest;
import co.edu.udistrital.acciones.m1identidad.application.dto.LoginRequest;
import co.edu.udistrital.acciones.m1identidad.application.service.UserApplicationService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.RegistrationProfileOutbox;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.RefreshTokenService;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.*;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountManagementIntegrationTest {
    private static final String SECRET = "management-fixture-secret-0123456789abcdef0123456789abcdef";
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");
    @Container static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    private static final Map<String, String> seeds = new ConcurrentHashMap<>();
    private static final AtomicBoolean profileAvailable = new AtomicBoolean(true);
    private static final HttpServer profile = profileServer();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.rabbitmq.host", rabbit::getHost);
        r.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        r.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        r.add("spring.rabbitmq.password", rabbit::getAdminPassword);
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("CIFRADO_KEY", () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        r.add("app.jwt.secret", () -> SECRET);
        r.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        r.add("app.profile-url", () -> "http://localhost:" + profile.getAddress().getPort());
        r.add("app.catalog-url", () -> "http://localhost:" + profile.getAddress().getPort());
        r.add("app.profile-outbox.delay-ms", () -> "3600000");
        r.add("app.password-reset.outbox.enabled", () -> "false");
    }

    @Autowired TestRestTemplate http;
    @Autowired UserApplicationService users;
    @Autowired RegistrationProfileOutbox outbox;
    @Autowired RefreshTokenService refresh;
    @Autowired JdbcTemplate sql;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redisStore;

    @BeforeEach void prepareClient() {
        http.getRestTemplate().setRequestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory());
        // Each case owns its outbox fixtures; the dispatcher processes at most ten rows per batch.
        sql.update("delete from outbox_evento");
        seeds.clear();
        profileAvailable.set(true);
    }

    @AfterAll static void close() { profile.stop(0); }

    @Test
    void registrationRequiresExplicitConsentAndStrongPasswordBeforePersisting() {
        Map<String, Object> body = registration();
        body.remove("aceptoPoliticaDatos");
        assertThat(http.postForEntity("/api/v1/auth/register", body, Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        body.put("aceptoPoliticaDatos", false);
        assertThat(http.postForEntity("/api/v1/auth/register", body, Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        body.put("aceptoPoliticaDatos", true);
        body.put("password", "abcdefghij");
        assertThat(http.postForEntity("/api/v1/auth/register", body, Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sql.queryForObject("select count(*) from usuario where correo=?", Long.class, body.get("correo"))).isZero();
        body.put("password", "Password1234");
        body.put("sectoresInteres", List.of("UNKNOWN_SECTOR"));
        assertThat(http.postForEntity("/api/v1/auth/register", body, Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sql.queryForObject("select count(*) from usuario where correo=?", Long.class, body.get("correo"))).isZero();
    }

    @Test
    void profileUpdatesOnlyAuthenticatedOwnerAndMonthlySubscribersReflectConsent() {
        long id = register();
        sql.update("update usuario set estado_usuario='ACTIVO' where id=?", id);
        var updated = exchange("/api/v1/users/me", HttpMethod.PUT,
                Map.of("nombres", "Actualizado", "nivelInversionista", "EXPERIMENTADO", "solicitaReporteMensual", true), token(id, "INVERSIONISTA"));
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).containsEntry("nombres", "Actualizado");
        assertThat(sql.queryForObject("select solicita_reporte_mensual from usuario where id=?", Boolean.class, id)).isTrue();
        var subscribers = exchange("/internal/users/monthly-report-subscribers", HttpMethod.GET, null, serviceToken("m8-notificaciones", "900000008"));
        assertThat(subscribers.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(subscribers.getBody().toString()).contains("userId=" + id);
        assertThat(exchange("/api/v1/users/me", HttpMethod.PUT, Map.of("nombres", "Otro"), serviceToken("m8-notificaciones", "900000008")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void passwordRequiresCurrentSecretThenRevokesRefresh() {
        long id = register();
        refresh.store(id, "refresh-fixture");
        var rejected = exchange("/api/v1/users/me/password", HttpMethod.POST,
                Map.of("currentPassword", "wrong", "newPassword", "NuevaClave123"), token(id, "INVERSIONISTA"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refresh.get(id)).isEqualTo("refresh-fixture");
        var accepted = exchange("/api/v1/users/me/password", HttpMethod.POST,
                Map.of("currentPassword", "Password1234", "newPassword", "NuevaClave123"), token(id, "INVERSIONISTA"));
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(refresh.get(id)).isNull();
        assertThat(sql.queryForObject("select count(*) from outbox_evento where agregado_id=? and tipo_evento='m1.recuperacion.completada'", Long.class, Long.toString(id))).isEqualTo(1);
    }

    @Test
    void administratorChangesStateWithTraceAndRestrictedUserCannotTrade() {
        long actor = register();
        long target = register();
        sql.update("update usuario set estado_usuario='ACTIVO' where id in (?,?)", actor, target);
        var forbidden = exchange("/internal/admin/users/" + target + "/status", HttpMethod.PATCH,
                Map.of("estado", "BLOQUEADO", "motivo", "Fixture"), token(target, "INVERSIONISTA"));
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var changed = exchange("/internal/admin/users/" + target + "/status", HttpMethod.PATCH,
                Map.of("estado", "OPERACIONES_RESTRINGIDAS", "motivo", "Revisión fixture"), token(actor, "ADMINISTRADOR"));
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sql.queryForObject("select count(*) from historial_estado_usuario where usuario_id=? and cambiado_por_usuario_id=? and motivo=?", Long.class, target, actor, "Revisión fixture")).isEqualTo(1);
        var status = exchange("/internal/users/" + target + "/trading-status", HttpMethod.GET, null, serviceToken("m5-ordenes-ejecucion", "900000005"));
        assertThat(status.getBody()).containsEntry("tradingAllowed", false);
        assertThat(exchange("/internal/users/" + target + "/trading-status", HttpMethod.GET, null, serviceToken("m11-reportes", "900000011")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void reportingIsScopedAndAdminListDoesNotExposeSecrets() {
        long actor = register();
        sql.update("update usuario set estado_usuario='ACTIVO' where id=?", actor);
        assertThat(exchange("/internal/reporting/users", HttpMethod.GET, null, token(actor, "DIRECTIVO")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var counts = exchange("/internal/reporting/users", HttpMethod.GET, null, serviceToken("m11-reportes", "900000011"));
        assertThat(counts.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(counts.getBody()).containsKeys("registeredUsers", "registeredInPeriod", "activeUsers", "byLevel");
        var listing = exchange("/internal/admin/users", HttpMethod.GET, null, token(actor, "ADMINISTRADOR"));
        assertThat(listing.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listing.getBody().toString()).doesNotContain("password", "cifrado", "numeroDocumento");
    }

    @Test
    void registrationInterestsSurviveProfileFailureAndRetryWithServiceIdentity() {
        profileAvailable.set(false);
        long id = users.register(new RegisterUserRequest("Nombre", "Apellido", "CC", UUID.randomUUID().toString(),
                UUID.randomUUID() + "@example.test", "Password1234", "PRINCIPIANTE", "3000000000",
                true, Set.of("NASDAQ"), Set.of("TECHNOLOGY"))).getId();
        outbox.dispatch();
        assertThat(sql.queryForObject("select publicado_en is null from outbox_evento where agregado_id=? and tipo_evento='m1.perfil.inicializado'", Boolean.class, Long.toString(id))).isTrue();
        profileAvailable.set(true);
        outbox.dispatch();
        assertThat(sql.queryForObject("select publicado_en is not null from outbox_evento where agregado_id=? and tipo_evento='m1.perfil.inicializado'", Boolean.class, Long.toString(id))).isTrue();
        assertThat(seeds.get("/internal/profile/" + id + "/seed")).contains("NASDAQ", "TECHNOLOGY");
    }

    @Test
    void investorAndManagersReceiveMatchingProfileAndJwtRolesAfterNormalMfa() {
        for (String role : List.of("INVERSIONISTA", "ADMINISTRADOR", "DIRECTIVO")) {
            long id = register();
            if (!"INVERSIONISTA".equals(role)) {
                sql.update("insert into usuario_rol(usuario_id,rol,asignado_en) values(?,?,now()),(?,'INVERSIONISTA',now())",
                        id, role, id);
            }
            String email = sql.queryForObject("select correo from usuario where id=?", String.class, id);
            var challenge = users.login(new LoginRequest(email, "Password1234"));
            assertThat(challenge).containsEntry("requiresMfa", true).doesNotContainKeys("accessToken", "refreshToken");
            var verified = users.verifyMfa(id, redisStore.opsForValue().get("mfa:" + id));
            assertThat(verified).containsEntry("verified", true);
            String accessToken = (String) verified.get("accessToken");
            var claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                    .build().parseSignedClaims(accessToken).getPayload();
            assertThat(claims.get("roles")).isEqualTo(List.of(role));
            var profileResponse = exchange("/api/v1/users/me", HttpMethod.GET, null, accessToken);
            assertThat(profileResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(profileResponse.getBody().get("roles")).isEqualTo(List.of(role));
            var updated = exchange("/api/v1/users/me", HttpMethod.PUT, Map.of("nombres", "Perfil propio"), accessToken);
            assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(updated.getBody().get("roles")).isEqualTo(List.of(role));
            var passwordResponse = exchange("/api/v1/users/me/password", HttpMethod.POST,
                    Map.of("currentPassword", "Password1234", "newPassword", "NuevaClave123"), accessToken);
            assertThat(passwordResponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
            assertThat(refresh.get(id)).isNull();
        }
    }

    @Test
    void monthlyReportsExcludeManagersEvenWithLegacyInvestorRoleAndOldOptIn() {
        long investor = register();
        sql.update("update usuario set estado_usuario='ACTIVO',solicita_reporte_mensual=true where id=?", investor);
        List<Long> managers = new ArrayList<>();
        for (String role : List.of("ADMINISTRADOR", "DIRECTIVO", "ADMIN")) {
            long id = register();
            managers.add(id);
            sql.update("update usuario set estado_usuario='ACTIVO',solicita_reporte_mensual=true where id=?", id);
            sql.update("insert into usuario_rol(usuario_id,rol,asignado_en) values(?,?,now()),(?,'INVERSIONISTA',now())",
                    id, role, id);
        }
        var response = exchange("/internal/users/monthly-report-subscribers", HttpMethod.GET, null,
                serviceToken("m8-notificaciones", "900000008"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> content = (List<Map<String, Object>>) response.getBody().get("content");
        var identifiers = content.stream().map(row -> ((Number) row.get("userId")).longValue()).toList();
        assertThat(identifiers).contains(investor);
        for (Long id : managers) assertThat(identifiers).doesNotContain(id);
    }

    private long register() {
        return users.register(new RegisterUserRequest("Nombre", "Apellido", "CC", UUID.randomUUID().toString(),
                UUID.randomUUID() + "@example.test", "Password1234", "PRINCIPIANTE", "3000000000")).getId();
    }

    private Map<String, Object> registration() {
        return new HashMap<>(Map.of("nombres", "Nombre", "apellidos", "Apellido", "tipoDocumento", "CC",
                "numeroDocumento", UUID.randomUUID().toString(), "correo", UUID.randomUUID() + "@example.test",
                "password", "Password1234", "nivelInversionista", "PRINCIPIANTE", "celular", "3000000000", "aceptoPoliticaDatos", true));
    }

    private ResponseEntity<Map> exchange(String path, HttpMethod method, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private String token(long id, String role) {
        if (refresh.sessionId(id)==null) refresh.store(id,"fixture-refresh-"+UUID.randomUUID());
        return sign(Long.toString(id), null, List.of(role));
    }
    private String serviceToken(String issuer, String subject) { return sign(subject, issuer, List.of("SISTEMA")); }
    private String sign(String subject, String issuer, List<String> roles) {
        var builder = Jwts.builder().subject(subject).claim("roles", roles).issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(300)));
        if (issuer != null) builder.issuer(issuer);
        else builder.claim("sid",refresh.sessionId(Long.parseLong(subject)));
        return builder.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private static HttpServer profileServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/instruments/sectors", request -> {
                byte[] body = "[{\"code\":\"TECHNOLOGY\"}]".getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().add("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
                request.close();
            });
            server.createContext("/internal/profile/", request -> {
                if (!profileAvailable.get()) { request.sendResponseHeaders(503, -1); request.close(); return; }
                String authorization = request.getRequestHeaders().getFirst("Authorization");
                var claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                        .build().parseSignedClaims(authorization.substring(7)).getPayload();
                if (!"900000001".equals(claims.getSubject()) || !"m1-identidad".equals(claims.getIssuer())) {
                    request.sendResponseHeaders(403, -1); request.close(); return;
                }
                seeds.put(request.getRequestURI().getPath(), new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                request.sendResponseHeaders(204, -1);
                request.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException unavailable) { throw new ExceptionInInitializerError(unavailable); }
    }
}
