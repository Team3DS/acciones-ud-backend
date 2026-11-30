package co.edu.udistrital.acciones.m10suscripcionespagos.integration;

import co.edu.udistrital.acciones.m10suscripcionespagos.application.exception.RecursoNoEncontradoException;
import co.edu.udistrital.acciones.m10suscripcionespagos.infrastructure.publicid.PublicBillingIds;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@Testcontainers
class PublicBillingIdsIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static JdbcTemplate sql;
    private static PublicBillingIds ids;
    private static Map<String, String> before;
    private static String reference;

    @BeforeAll static void migrateExistingHistory() {
        var datasource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(datasource).target("6").load().migrate();
        sql = new JdbcTemplate(datasource);
        sql.update("""
                INSERT INTO sesion_checkout(id,user_id,precio_plan_id,stripe_session_id,url,estado,idempotency_key,creado_en,expira_en)
                VALUES(51,42,1,'cs_preserved','https://checkout.stripe.test/owned','COMPLETADA','preserved',now(),now()+interval '1 day')
                """);
        sql.update("""
                INSERT INTO suscripcion(id,user_id,precio_plan_id,stripe_subscription_id,estado,periodo_inicio,periodo_fin,cancelar_al_final,creado_en,actualizado_en)
                VALUES(52,42,1,'sub_preserved','ACTIVA',now(),now()+interval '1 month',false,now(),now())
                """);
        sql.update("""
                INSERT INTO recibo(id,suscripcion_id,stripe_invoice_id,numero,monto,moneda,estado,intento,emitido_en,actualizado_en)
                VALUES(53,52,'in_preserved','INV-53',12.34,'USD','PAGADO',1,now(),now())
                """);
        before = Map.of("sesion_checkout", row("sesion_checkout"), "suscripcion", row("suscripcion"), "recibo", row("recibo"));
        Flyway.configure().dataSource(datasource).load().migrate();
        ids = new PublicBillingIds(sql);
        reference = sql.queryForObject("SELECT public_id::text FROM suscripcion WHERE id=52", String.class);
    }

    @Test void backfillPreservesEveryOriginalColumnAndReferencesArePersistent() {
        before.forEach((table, expected) -> assertThat(row(table)).as(table).isEqualTo(expected));
        for (String table : before.keySet()) {
            UUID first = sql.queryForObject("SELECT public_id FROM " + table, UUID.class);
            assertThat(first.version()).isEqualTo(7);
            assertThat(first.variant()).isEqualTo(2);
            assertThat(sql.queryForObject("SELECT public_id FROM " + table, UUID.class)).isEqualTo(first);
        }
        assertThat(sql.queryForObject("SELECT count(DISTINCT public_uuid_v7()) FROM generate_series(1,10000)", Integer.class)).isEqualTo(10000);
    }

    @Test void onlyTheOwnerCanResolveUuidAndNumericPathsNeverResolve() {
        assertThat(ids.ownedSubscription(reference, 42)).isEqualTo(52);
        assertThatThrownBy(() -> ids.ownedSubscription(reference, 43)).isInstanceOf(RecursoNoEncontradoException.class);
        assertThatThrownBy(() -> ids.ownedSubscription("52", 42)).isInstanceOf(RecursoNoEncontradoException.class);
        assertThatThrownBy(() -> ids.ownedSubscription("01951c77-2e20-7000-8000-000000000099", 42)).isInstanceOf(RecursoNoEncontradoException.class);
        assertThatThrownBy(() -> ids.ownedSubscription(UUID.randomUUID().toString(), 42)).isInstanceOf(RecursoNoEncontradoException.class);
        assertThat(sql.queryForObject("SELECT stripe_subscription_id FROM suscripcion WHERE id=52", String.class)).isEqualTo("sub_preserved");
    }

    @Test void defaultsAndConstraintsApplyToEveryBillingResource() {
        for (String table : before.keySet()) {
            UUID existing = sql.queryForObject("SELECT public_id FROM " + table, UUID.class);
            assertThatThrownBy(() -> sql.update("UPDATE " + table + " SET public_id=NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> sql.update("UPDATE " + table + " SET public_id=?", UUID.randomUUID()))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(sql.queryForObject("SELECT public_id FROM " + table, UUID.class)).isEqualTo(existing);
        }
        UUID newId = sql.queryForObject("""
                INSERT INTO sesion_checkout(user_id,precio_plan_id,stripe_session_id,url,estado,idempotency_key,creado_en,expira_en)
                VALUES(43,1,'cs_new','https://checkout.stripe.test/new','ABIERTA','new',now(),now()+interval '1 day') RETURNING public_id
                """, UUID.class);
        assertThat(newId.version()).isEqualTo(7);
        assertThatThrownBy(() -> sql.update("UPDATE sesion_checkout SET public_id=? WHERE stripe_session_id='cs_new'",
                sql.queryForObject("SELECT public_id FROM sesion_checkout WHERE id=51", UUID.class)))
                .isInstanceOf(DataIntegrityViolationException.class);
        sql.update("DELETE FROM sesion_checkout WHERE stripe_session_id='cs_new'");
    }

    private static String row(String table) {
        // Table names are a fixed test-only allowlist above, never user input.
        return sql.queryForObject("SELECT (to_jsonb(t)-'public_id')::text FROM " + table + " t", String.class);
    }
}
