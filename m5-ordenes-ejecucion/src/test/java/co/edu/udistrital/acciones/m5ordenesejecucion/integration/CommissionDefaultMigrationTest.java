package co.edu.udistrital.acciones.m5ordenesejecucion.integration;

import static org.assertj.core.api.Assertions.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.math.BigDecimal;

@Testcontainers
class CommissionDefaultMigrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void newDefaultIsTwoPercentWithoutMutatingHistoricOrCustomRates() {
        var data =
                new DriverManagerDataSource(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(data).target("2").load().migrate();
        var jdbc = new JdbcTemplate(data);
        jdbc.update(
                "UPDATE configuracion_comision SET porcentaje=0.0015,motivo='Tasa"
                    + " personalizada',creado_por_usuario_id=9 WHERE id=2");
        Flyway.configure().dataSource(data).load().migrate();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT porcentaje FROM configuracion_comision WHERE id=1",
                                BigDecimal.class))
                .isEqualByComparingTo("0.0020");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT porcentaje FROM configuracion_comision WHERE"
                                    + " mercado_codigo='NYSE' AND vigente_hasta IS NULL",
                                BigDecimal.class))
                .isEqualByComparingTo("0.0200");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT porcentaje FROM configuracion_comision WHERE"
                                    + " mercado_codigo='NASDAQ' AND vigente_hasta IS NULL",
                                BigDecimal.class))
                .isEqualByComparingTo("0.0015");
    }
}
