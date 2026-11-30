package co.edu.udistrital.acciones.m1identidad.integration;

import co.edu.udistrital.acciones.m1identidad.Application;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.JpaUserRepository;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.RabbitMfaNotificationAdapter;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.RabbitConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class RegistrationVerificationIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");
    @Container static GenericContainer<?> redisContainer = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);
        registry.add("spring.data.redis.host", redisContainer::getHost);
        registry.add("spring.data.redis.port", () -> redisContainer.getMappedPort(6379));
        registry.add("CIFRADO_KEY", () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        registry.add("app.jwt.secret", () -> "test-jwt-secret-0123456789abcdef0123456789abcdef-for-integration");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate sql;
    @Autowired StringRedisTemplate redis;
    @Autowired RabbitTemplate broker;
    @Autowired AmqpAdmin admin;
    @Autowired ObjectMapper json;
    @Autowired javax.sql.DataSource dataSource;
    @SpyBean JpaUserRepository users;
    @SpyBean RabbitMfaNotificationAdapter notification;

    @Test
    void registrationProducesWelcomeOtpAndVerifiesWithoutAnotherLogin() throws Exception {
        Queue queue = new Queue("registration-fixture-" + UUID.randomUUID(), false, false, false);
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange(RabbitConfig.EVENTS_EXCHANGE))
                .with(RabbitMfaNotificationAdapter.REGISTRATION_EVENT_TYPE));
        try {
            Map<String, Object> request = registration(UUID.randomUUID().toString());
            var response = register(request);
            assertEquals(200, response.getStatusCode().value());
            Map<?, ?> body = response.getBody();
            assertEquals(body.get("id"), body.get("userId"));
            assertEquals(true, body.get("requiresMfa"));
            assertFalse(body.containsKey("accessToken"));
            assertFalse(body.containsKey("refreshToken"));
            long id = ((Number) body.get("userId")).longValue();
            String code = redis.opsForValue().get("mfa:" + id);
            assertNotNull(code);
            Message message = broker.receive(queue.getName(), 5000);
            assertNotNull(message);
            var envelope = json.readTree(message.getBody());
            assertEquals(code, envelope.path("payload").path("code").asText());
            assertEquals(body.get("expiresAt"), envelope.path("payload").path("expiresAt").asText());
            assertEquals(request.get("correo"), envelope.path("payload").path("email").asText());
            var verified = http.postForEntity("/api/v1/auth/mfa/verify", Map.of("userId", id, "code", code), Map.class);
            assertEquals(true, verified.getBody().get("verified"));
            assertNotNull(verified.getBody().get("accessToken"));
            assertEquals("ACTIVO", sql.queryForObject("select estado_usuario from usuario where id=?", String.class, id));
            assertNotNull(sql.queryForObject("select correo_verificado_en from usuario where id=?", java.sql.Timestamp.class, id));
            assertNull(broker.receive(queue.getName(), 100));
        } finally { admin.deleteQueue(queue.getName()); }
    }

    @Test
    void sameDocumentWithAnotherEmailAndOuterSpacesIsRejected() {
        String document = UUID.randomUUID().toString();
        assertEquals(200, register(registration(document)).getStatusCode().value());
        Map<String, Object> duplicate = registration(" " + document + " ");
        var response = register(duplicate);
        assertEquals(400, response.getStatusCode().value());
        assertEquals("El documento ya está vinculado a una cuenta", response.getBody().get("error"));
        assertEquals(0, sql.queryForObject("select count(*) from usuario where correo=?", Integer.class, duplicate.get("correo")));
    }

    @Test
    void databaseUniqueIndexRejectsTheConcurrentRegistrationAfterBothPrechecksPass() throws Exception {
        String document = UUID.randomUUID().toString();
        CountDownLatch bothChecked = new CountDownLatch(2);
        doAnswer(invocation -> {
            boolean exists = (boolean) invocation.callRealMethod();
            bothChecked.countDown();
            assertTrue(bothChecked.await(10, TimeUnit.SECONDS));
            return exists;
        }).when(users).existsByNumeroDocumentoHash(any(byte[].class));
        try (var executor = Executors.newFixedThreadPool(2)) {
            Map<String, Object> first = registration(document);
            Map<String, Object> second = registration(document);
            var a = executor.submit(() -> register(first));
            var b = executor.submit(() -> register(second));
            var statuses = java.util.List.of(a.get(20, TimeUnit.SECONDS).getStatusCode().value(),
                    b.get(20, TimeUnit.SECONDS).getStatusCode().value()).stream().sorted().toList();
            assertEquals(java.util.List.of(200, 409), statuses);
            assertEquals(1, sql.queryForObject("select count(*) from usuario where correo in (?,?)", Integer.class,
                    first.get("correo"), second.get("correo")));
        }
    }

    @Test
    void failedOtpPublicationRollsBackTheNewUser() {
        Map<String, Object> request = registration(UUID.randomUUID().toString());
        doThrow(new AmqpException("synthetic broker failure")).when(notification)
                .registroSolicitado(anyLong(), eq((String) request.get("correo")), anyString(), any());

        assertEquals(503, register(request).getStatusCode().value());
        assertEquals(0, sql.queryForObject("select count(*) from usuario where correo=?", Integer.class, request.get("correo")));
    }

    @Test
    void additiveIndexMigrationRejectsLegacyDuplicatesAtomicallyAndKeepsTheOldColumnContract() throws Exception {
        String migration;
        try (var resource = getClass().getResourceAsStream("/db/manual/20261129_documento_unico.sql")) {
            assertNotNull(resource);
            migration = new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            // This session-local table shadows usuario without touching the integration accounts.
            statement.execute("create temporary table usuario(numero_documento_hash bytea not null)");
            try {
                statement.execute("insert into usuario values (decode('01','hex')),(decode('01','hex'))");
                var failure = assertThrows(java.sql.SQLException.class, () -> statement.execute(migration));
                assertEquals("P0001", failure.getSQLState());
                statement.execute("rollback");
                try (var rows = statement.executeQuery("select count(*) from usuario")) {
                    assertTrue(rows.next());
                    assertEquals(2, rows.getInt(1));
                }
                statement.execute("delete from usuario");
                statement.execute("insert into usuario values (decode('01','hex'))");
                statement.execute(migration);
                statement.execute(migration); // Re-running the additive installer is safe.
                statement.execute("insert into usuario values (decode('02','hex'))");
                var duplicate = assertThrows(java.sql.SQLException.class,
                        () -> statement.execute("insert into usuario values (decode('01','hex'))"));
                assertEquals("23505", duplicate.getSQLState());
            } finally { statement.execute("drop table usuario"); }
        }
    }

    private ResponseEntity<Map> register(Map<String, Object> request) {
        return http.postForEntity("/api/v1/auth/register", request, Map.class);
    }

    private static Map<String, Object> registration(String document) {
        return new LinkedHashMap<>(Map.of("nombres", "Registration", "apellidos", "Fixture", "tipoDocumento", "OTRO",
                "numeroDocumento", document, "correo", UUID.randomUUID() + "@example.test", "password", "fixture-password1",
                "nivelInversionista", "PRINCIPIANTE", "celular", "3000000000", "aceptoPoliticaDatos", true));
    }
}
