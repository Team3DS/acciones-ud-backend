package co.edu.udistrital.acciones.m3catalogomercados.application.service;

import co.edu.udistrital.acciones.m3catalogomercados.application.port.out.CatalogoRepositoryPort;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RestrictionService {
    private final JdbcTemplate jdbc;
    private final CatalogoRepositoryPort catalog;

    public RestrictionService(JdbcTemplate jdbc, CatalogoRepositoryPort catalog) { this.jdbc = jdbc; this.catalog = catalog; }

    public boolean isRestricted(String symbol, String market, Instant instant) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM trading_restriction WHERE cancelled_at IS NULL AND starts_at<=? AND ends_at>?
                AND ((target_type='MARKET' AND target_code=?) OR (target_type='INSTRUMENT' AND target_code=? AND market=?))
                """, Long.class, Timestamp.from(instant), Timestamp.from(instant), market, symbol, market);
        return count != null && count > 0;
    }

    public List<Map<String,Object>> list() {
        return jdbc.queryForList("SELECT id,target_type AS \"targetType\",target_code AS \"targetCode\",market,starts_at AS \"startsAt\",ends_at AS \"endsAt\",reason,actor_user_id AS \"actorUserId\",created_at AS \"createdAt\",cancelled_at AS \"cancelledAt\" FROM trading_restriction ORDER BY created_at DESC LIMIT 500");
    }

    @Transactional
    public Map<String,Object> create(Change request, String key, long actor) {
        if (key.isBlank() || key.length() > 128 || !request.startsAt().isBefore(request.endsAt())) throw new IllegalArgumentException("Vigencia o clave inválidas.");
        String market = request.market();
        if ("MARKET".equals(request.targetType())) {
            if (catalog.buscarMercado(request.targetCode()).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Mercado desconocido.");
            market = request.targetCode();
        } else {
            var instruments = catalog.buscarPorSimbolos(List.of(request.targetCode()), market);
            if (instruments.size() != 1) throw new IllegalArgumentException("Indique una acción y un mercado válidos sin ambigüedad.");
            market = instruments.getFirst().market().code();
        }
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", "restriction:" + key);
        List<Map<String,Object>> existing = jdbc.queryForList("SELECT * FROM trading_restriction WHERE request_key=?", key);
        if (!existing.isEmpty()) {
            Map<String,Object> old = existing.getFirst();
            if (((Number)old.get("actor_user_id")).longValue() != actor || !request.targetType().equals(old.get("target_type"))
                    || !request.targetCode().equals(old.get("target_code")) || !market.equals(old.get("market"))
                    || !request.reason().equals(old.get("reason")) || !request.startsAt().equals(instant(old.get("starts_at")))
                    || !request.endsAt().equals(instant(old.get("ends_at"))))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La clave ya corresponde a otra restricción.");
            return detail((UUID)old.get("id"));
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO trading_restriction(id,target_type,target_code,market,starts_at,ends_at,reason,actor_user_id,created_at,request_key) VALUES(?,?,?,?,?,?,?,?,?,?)",
                id, request.targetType(), request.targetCode(), market, Timestamp.from(request.startsAt()), Timestamp.from(request.endsAt()), request.reason(), actor, Timestamp.from(Instant.now()), key);
        return detail(id);
    }

    @Transactional
    public Map<String,Object> cancel(UUID id, long actor) {
        jdbc.update("UPDATE trading_restriction SET cancelled_at=CURRENT_TIMESTAMP,cancelled_by=? WHERE id=? AND cancelled_at IS NULL", actor, id);
        return detail(id);
    }

    private Map<String,Object> detail(UUID id) {
        var rows = jdbc.queryForList("SELECT id,target_type AS \"targetType\",target_code AS \"targetCode\",market,starts_at AS \"startsAt\",ends_at AS \"endsAt\",reason,actor_user_id AS \"actorUserId\",created_at AS \"createdAt\",cancelled_at AS \"cancelledAt\" FROM trading_restriction WHERE id=?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restricción desconocida.");
        return rows.getFirst();
    }

    private Instant instant(Object value) {
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        if (value instanceof java.time.OffsetDateTime timestamp) return timestamp.toInstant();
        throw new IllegalStateException("Instante almacenado inválido.");
    }

    public record Change(@NotNull @Pattern(regexp="MARKET|INSTRUMENT") String targetType,
            @NotNull @Pattern(regexp="[A-Z0-9][A-Z0-9_.-]{0,29}") String targetCode,
            @Pattern(regexp="[A-Z0-9_]{1,30}") String market,
            @NotNull Instant startsAt, @NotNull Instant endsAt, @NotBlank @Size(max=500) String reason) {
        public Change {
            startsAt=startsAt==null?null:startsAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            endsAt=endsAt==null?null:endsAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        }
    }
}
