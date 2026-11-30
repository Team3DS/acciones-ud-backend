package co.edu.udistrital.acciones.m2cuentasfondos.integration;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class PublicIdentifiersMigrationTest {
    @Container static PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test void legacyLedgerBackfillPreservesEveryOriginalColumnAndPublicIdsRemainStable() {
        var source = new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
        var jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target("6").load().migrate();
        jdbc.update("INSERT INTO cuenta(id,user_id,saldo_contable,saldo_disponible,saldo_reservado,creado_en,actualizado_en) VALUES(42,9001,123.45,123.45,0,now(),now())");
        jdbc.update("INSERT INTO movimiento(id,cuenta_id,tipo,monto,saldo_posterior,idempotency_key,creado_en) VALUES(52,42,'DEPOSITO',123.45,123.45,'preserved-legacy-key',now())");
        String originalAccount = jdbc.queryForObject("SELECT (to_jsonb(c)-'public_id')::text FROM cuenta c WHERE id=42",String.class);
        String originalMovement = jdbc.queryForObject("SELECT (to_jsonb(m)-'public_id')::text FROM movimiento m WHERE id=52",String.class);
        Flyway latest = Flyway.configure().dataSource(source).load();
        latest.migrate();
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(c)-'public_id')::text FROM cuenta c WHERE id=42",String.class)).isEqualTo(originalAccount);
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(m)-'public_id')::text FROM movimiento m WHERE id=52",String.class)).isEqualTo(originalMovement);
        UUID account = jdbc.queryForObject("SELECT public_id FROM cuenta WHERE id=42",UUID.class);
        UUID movement = jdbc.queryForObject("SELECT public_id FROM movimiento WHERE id=52",UUID.class);
        assertThat(account.version()).isEqualTo(7); assertThat(account.variant()).isEqualTo(2);
        assertThat(movement.version()).isEqualTo(7); assertThat(movement.variant()).isEqualTo(2);
        latest.migrate();
        assertThat(jdbc.queryForObject("SELECT public_id FROM cuenta WHERE id=42",UUID.class)).isEqualTo(account);
        assertThat(jdbc.queryForObject("SELECT public_id FROM movimiento WHERE id=52",UUID.class)).isEqualTo(movement);
        jdbc.update("INSERT INTO cuenta(user_id,creado_en,actualizado_en) VALUES(9002,now(),now())");
        UUID created = jdbc.queryForObject("SELECT public_id FROM cuenta WHERE user_id=9002",UUID.class);
        assertThat(created.version()).isEqualTo(7); assertThat(created).isNotEqualTo(account);
        assertThatThrownBy(() -> jdbc.update("UPDATE cuenta SET public_id=? WHERE user_id=9002", account))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE cuenta SET public_id=? WHERE user_id=9002", UUID.randomUUID()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movimiento WHERE id=52 AND cuenta_id=42 AND idempotency_key='preserved-legacy-key'",Integer.class)).isEqualTo(1);
    }
}
