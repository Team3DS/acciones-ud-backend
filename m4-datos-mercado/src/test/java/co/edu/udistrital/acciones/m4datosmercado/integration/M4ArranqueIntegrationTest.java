package co.edu.udistrital.acciones.m4datosmercado.integration;

import co.edu.udistrital.acciones.m4datosmercado.application.port.in.ObtenerHistoricoUseCase;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.AlpacaMarketDataPort;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.CatalogoClientPort;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.HistoricoRepositoryPort;
import co.edu.udistrital.acciones.m4datosmercado.domain.HistoricoCotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.awaitility.Awaitility.await;

@Testcontainers
@SpringBootTest
class M4ArranqueIntegrationTest {

    @Autowired
    ObtenerHistoricoUseCase historico;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HistoricoRepositoryPort repository;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockBean
    AlpacaMarketDataPort alpaca;

    @MockBean
    CatalogoClientPort catalogo;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("mercado_db")
            .withUsername("acciones_ud")
            .withPassword("acciones_ud");

    @Container
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        registry.add("spring.rabbitmq.host", rabbitmq::getHost);
        registry.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", redis::getFirstMappedPort);
        registry.add("app.alpaca.api-key", () -> "test-key");
        registry.add("app.alpaca.api-secret", () -> "test-secret");
        registry.add("app.alpaca.base-url", () -> "http://localhost:8080");
        registry.add("app.alpaca.data-feed", () -> "dummy-feed");
        registry.add("app.m3.base-url", () -> "http://localhost:8083");
        registry.add("app.m3.timeout-ms", () -> "5000");
        registry.add("app.websocket.endpoint", () -> "/market/ws");
        registry.add("app.websocket.heartbeat-interval", () -> "20000");
        registry.add("app.cache.quote-ttl-seconds", () -> "30");
        registry.add("app.cache.snapshot-ttl-seconds", () -> "300");
        registry.add("app.jwt.secret", () -> "clave-secreta-para-testing-minimo-32-chars");
    }

    @Test
    void contextLoads() {
    }

    @Test
    void historicoPersisteEnPostgresSinTransaccionReadOnlyYRefrescaVelaAbierta() {
        Instant from = Instant.parse("2026-11-25T15:00:00Z");
        Instant to = from.plusSeconds(3600);
        var primera = new HistoricoCotizacion("AAPL", BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE,
                BigDecimal.ONE, 100L, from, Intervalo.M1);
        var corregida = new HistoricoCotizacion("AAPL", BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE,
                BigDecimal.TEN, 120L, from, Intervalo.M1);
        when(catalogo.validarSimbolo("AAPL")).thenReturn(true);
        when(alpaca.obtenerHistorico("AAPL", from, to, Intervalo.M1)).thenReturn(List.of(primera), List.of(corregida));

        assertEquals(BigDecimal.ONE, historico.obtenerHistorico("AAPL", from, to, Intervalo.M1).getFirst().getClose());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM historico_cotizacion WHERE symbol='AAPL'", Integer.class));
        assertEquals(BigDecimal.TEN, historico.obtenerHistorico("AAPL", from, to, Intervalo.M1).getFirst().getClose());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM historico_cotizacion WHERE symbol='AAPL'", Integer.class));
        assertEquals(0, BigDecimal.TEN.compareTo(jdbc.queryForObject("SELECT close FROM historico_cotizacion WHERE symbol='AAPL'", BigDecimal.class)));
        assertEquals(120L, jdbc.queryForObject("SELECT volume FROM historico_cotizacion WHERE symbol='AAPL'", Long.class));
    }

    @Test
    void cargasConcurrentesDeUnaSerieEsperanElCommitSinDuplicarLaPrimeraVela() throws Exception {
        Instant timestamp = Instant.parse("2026-11-25T15:00:00Z");
        var primera = new HistoricoCotizacion("MSFT", BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE,
                BigDecimal.ONE, 100L, timestamp, Intervalo.M1);
        var segunda = new HistoricoCotizacion("MSFT", BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE,
                BigDecimal.TEN, 120L, timestamp, Intervalo.M1);
        CountDownLatch firstSaved = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                repository.saveAll(List.of(primera));
                firstSaved.countDown();
                try {
                    if (!allowCommit.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("No se liberó la prueba");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }));
            assertTrue(firstSaved.await(10, TimeUnit.SECONDS));
            var second = executor.submit(() -> repository.saveAll(List.of(segunda)));
            try {
                // Confirma una espera real en PostgreSQL, sin depender de carreras ni sleeps.
                await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND NOT granted", Integer.class) > 0);
            } finally {
                allowCommit.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            allowCommit.countDown();
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM historico_cotizacion WHERE symbol='MSFT'", Integer.class));
        assertEquals(0, BigDecimal.TEN.compareTo(jdbc.queryForObject("SELECT close FROM historico_cotizacion WHERE symbol='MSFT'", BigDecimal.class)));
    }
}
