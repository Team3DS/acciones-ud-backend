package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.persistence;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.LimiteOrdenRepositoryPort;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;

@Repository
public class JdbcLimiteOrdenRepository implements LimiteOrdenRepositoryPort {
    private final JdbcTemplate jdbc;

    public JdbcLimiteOrdenRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void bloquearUsuario(long user) {
        jdbc.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?,0))",
                result -> {
                    while (result.next()) {
                        result.getObject(1);
                    }
                },
                "m5-order-user:" + user);
    }

    public long contar(long user, Instant from, Instant until) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM orden WHERE usuario_id=? AND creada_en>=? AND creada_en<?",
                Long.class,
                user,
                Timestamp.from(from),
                Timestamp.from(until));
    }
}
