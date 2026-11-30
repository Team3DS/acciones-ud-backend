package co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.publicid;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import co.edu.udistrital.acciones.m2cuentasfondos.application.exception.RecursoNoEncontradoException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Public identifiers never replace the ledger's primary or foreign keys. */
@Repository
public class PublicAccountIds {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public PublicAccountIds(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public String accountId(long userId) {
        return jdbc.query("SELECT public_id FROM cuenta WHERE user_id=?",
                (row, index) -> row.getObject(1, UUID.class).toString(), userId).stream().findFirst().orElse(null);
    }

    public long ownedAccount(String reference, long userId) {
        UUID id = canonical(reference);
        return jdbc.query("SELECT user_id FROM cuenta WHERE public_id=? AND user_id=?",
                (row, index) -> row.getLong(1), id, userId).stream().findFirst()
                .orElseThrow(PublicAccountIds::missing);
    }

    public String movementId(long id) {
        String value = movementIds(java.util.List.of(id)).get(id);
        if (value == null) throw new IllegalStateException("Missing persisted public movement identifier");
        return value;
    }

    public Map<Long,String> movementIds(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<Long,String> result = new HashMap<>();
        namedJdbc.query("SELECT id,public_id FROM movimiento WHERE id IN (:ids)", Map.of("ids", ids),
                row -> { result.put(row.getLong(1), row.getObject(2, UUID.class).toString()); });
        return Map.copyOf(result);
    }

    private static UUID canonical(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value) || id.version()!=7 || id.variant()!=2) throw missing();
            return id;
        } catch (IllegalArgumentException invalid) { throw missing(); }
    }

    private static RecursoNoEncontradoException missing() {
        return new RecursoNoEncontradoException("Cuenta no encontrada");
    }
}
