package co.edu.udistrital.acciones.m5ordenesejecucion.integration;

import static org.assertj.core.api.Assertions.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.*;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Testcontainers
class ReportingAdminIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static final String SECRET = "m5-reporting-admin-tests-at-least-thirty-two-bytes";
    static JdbcTemplate jdbc;
    static TransactionTemplate transaction;
    static ReportingController reporting;
    static CommissionAdminController commissions;

    @BeforeAll
    static void setup() {
        var data =
                new DriverManagerDataSource(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(data).load().migrate();
        jdbc = new JdbcTemplate(data);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(data));
        reporting = new ReportingController(jdbc, new JwtProperties(SECRET));
        commissions = new CommissionAdminController(jdbc);
    }

    @BeforeEach
    void clear() {
        jdbc.update("TRUNCATE orden CASCADE");
        jdbc.update("DELETE FROM commission_admin_request");
    }

    @Test
    void reportUsesOwnerHalfOpenPeriodAndConfirmedCostWithoutMultiplyingJoins() {
        long order = order(7, "MSFT");
        long other = order(8, "AAPL");
        long execution = fill(order, 2, "70", "2.80", "2026-11-20T15:00:00Z");
        fill(order, 1, "70", "1.40", "2026-11-21T00:00:00Z");
        fill(other, 1, "100", "2", "2026-11-20T15:00:00Z");
        jdbc.update(
                "INSERT INTO"
                    + " confirmacion_ejecucion(ejecucion_orden_id,servicio_participante,precio_promedio_costo,confirmada_en)"
                    + " VALUES(?,'PORTAFOLIO',50,CURRENT_TIMESTAMP)",
                execution);
        jdbc.update(
                "INSERT INTO"
                    + " confirmacion_ejecucion(ejecucion_orden_id,servicio_participante,confirmada_en)"
                    + " VALUES(?,'FONDOS',CURRENT_TIMESTAMP)",
                execution);
        var page =
                reporting.transactions(
                        7L,
                        Instant.parse("2026-11-20T00:00:00Z"),
                        Instant.parse("2026-11-21T00:00:00Z"),
                        0,
                        null,
                        500,
                        token(),
                        null);
        assertThat(page.content()).hasSize(1);
        var row = page.content().getFirst();
        assertThat(row.userId()).isEqualTo(7);
        assertThat(row.gross()).isEqualByComparingTo("140.00");
        assertThat(row.net()).isEqualByComparingTo("137.20");
        assertThat(row.realizedGross()).isEqualByComparingTo("40.00");
    }

    @Test
    void absentCostIsNullAndPaginationKeepsSnapshot() {
        long order = order(7, "MSFT");
        fill(order, 1, "70", "1.4", "2026-11-20T15:00:00Z");
        fill(order, 1, "75", "1.5", "2026-11-20T16:00:00Z");
        var first =
                reporting.transactions(
                        7L,
                        Instant.parse("2026-11-20T00:00:00Z"),
                        Instant.parse("2026-11-21T00:00:00Z"),
                        0,
                        null,
                        1,
                        token(),
                        null);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.content().getFirst().realizedGross()).isNull();
        fill(order, 1, "80", "1.6", "2026-11-20T17:00:00Z");
        var last =
                reporting.transactions(
                        7L,
                        Instant.parse("2026-11-20T00:00:00Z"),
                        Instant.parse("2026-11-21T00:00:00Z"),
                        first.nextAfterId(),
                        first.snapshotId(),
                        1,
                        token(),
                        null);
        assertThat(last.hasMore()).isFalse();
        assertThat(last.content()).hasSize(1);
    }

    @Test
    void commissionChangePreservesExistingOrderRateAndIsIdempotent() {
        long order = order(7, "MSFT");
        BigDecimal before =
                jdbc.queryForObject(
                        "SELECT c.porcentaje FROM orden o JOIN configuracion_comision c ON"
                            + " o.configuracion_comision_id=c.id WHERE o.id=?",
                        BigDecimal.class,
                        order);
        var caller = new AuthenticatedUser(9L, Set.of("ADMINISTRADOR"));
        var request =
                new CommissionAdminController.Change(new BigDecimal("0.0300"), "Ajuste académico");
        var changed =
                transaction.execute(
                        status -> commissions.update("NYSE", request, "test-key", caller));
        var repeated =
                transaction.execute(
                        status -> commissions.update("NYSE", request, "test-key", caller));
        assertThat(repeated.get("id")).isEqualTo(changed.get("id"));
        assertThat((BigDecimal) changed.get("porcentaje")).isEqualByComparingTo("0.03");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT c.porcentaje FROM orden o JOIN configuracion_comision c ON"
                                    + " o.configuracion_comision_id=c.id WHERE o.id=?",
                                BigDecimal.class,
                                order))
                .isEqualByComparingTo(before);
        assertThatThrownBy(
                        () ->
                                transaction.execute(
                                        status ->
                                                commissions.update(
                                                        "NYSE",
                                                        new CommissionAdminController.Change(
                                                                new BigDecimal("0.04"), "Distinto"),
                                                        "test-key",
                                                        caller)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void nonAdminCannotChangeCommissions() {
        assertThatThrownBy(
                        () ->
                                commissions.update(
                                        "NYSE",
                                        new CommissionAdminController.Change(
                                                new BigDecimal("0.02"), "Ajuste"),
                                        "key",
                                        new AuthenticatedUser(7L, Set.of("INVERSIONISTA"))))
                .isInstanceOf(ResponseStatusException.class);
    }

    private long order(long owner, String symbol) {
        Long config =
                jdbc.queryForObject(
                        "SELECT id FROM configuracion_comision WHERE mercado_codigo='NYSE' AND"
                            + " vigente_hasta IS NULL ORDER BY vigente_desde DESC LIMIT 1",
                        Long.class);
        return jdbc.queryForObject(
                "INSERT INTO"
                    + " orden(usuario_id,accion_id,ticker,tipo_orden,lado_orden,vigencia_orden,estado_orden,configuracion_comision_id,cantidad,precio_estimado,client_order_id,creada_en,actualizada_en)"
                    + " VALUES(?,1,?,'MARKET','VENTA','DIA','EJECUTADA',?,20,70,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)"
                    + " RETURNING id",
                Long.class,
                owner,
                symbol,
                config,
                UUID.randomUUID());
    }

    private long fill(long order, int quantity, String price, String fee, String at) {
        return jdbc.queryForObject(
                "INSERT INTO"
                    + " ejecucion_orden(orden_id,broker_execution_id,cantidad,precio_ejecucion,comision,ejecutada_en,registrada_en)"
                    + " VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP) RETURNING id",
                Long.class,
                order,
                UUID.randomUUID().toString(),
                quantity,
                new BigDecimal(price),
                new BigDecimal(fee),
                Timestamp.from(Instant.parse(at)));
    }

    private String token() {
        return "Bearer "
                + Jwts.builder()
                        .subject("900000011")
                        .issuer("m11-reportes")
                        .claim("roles", List.of("SISTEMA"))
                        .expiration(Date.from(Instant.now().plusSeconds(60)))
                        .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                        .compact();
    }
}
