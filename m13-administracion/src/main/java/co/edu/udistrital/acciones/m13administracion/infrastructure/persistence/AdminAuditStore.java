package co.edu.udistrital.acciones.m13administracion.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class AdminAuditStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;

    public AdminAuditStore(JdbcTemplate jdbc, ObjectMapper mapper, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.mapper = mapper; this.transaction = new TransactionTemplate(manager);
    }

    public JsonNode perform(long actor, String key, String resource, JsonNode command, Supplier<JsonNode> action) {
        if (key.isBlank() || key.length() > 128) throw new IllegalArgumentException("La clave de idempotencia admite hasta 128 caracteres.");
        Outcome result = transaction.execute(status -> {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", "admin:" + key);
            var previous = jdbc.queryForList("SELECT * FROM admin_action WHERE request_key=?", key);
            if (!previous.isEmpty()) {
                var row = previous.getFirst();
                if (((Number)row.get("actor_user_id")).longValue() != actor || !resource.equals(row.get("resource"))
                        || !command.equals(parse(row.get("command").toString())))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "La clave ya corresponde a otra acción.");
                if ("SUCCEEDED".equals(row.get("status"))) return new Outcome(parse(row.get("response").toString()), null);
            } else {
                jdbc.update("INSERT INTO admin_action(request_key,actor_user_id,resource,command,status,created_at,updated_at) VALUES(?,?,?,?::jsonb,'REQUESTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", key, actor, resource, command.toString());
            }
            try {
                JsonNode response = action.get();
                if (response == null) response = mapper.createObjectNode().put("completed", true);
                jdbc.update("UPDATE admin_action SET status='SUCCEEDED',response=?::jsonb,updated_at=CURRENT_TIMESTAMP,last_error=NULL WHERE request_key=?", response.toString(), key);
                return new Outcome(response, null);
            } catch (ResponseStatusException ex) {
                jdbc.update("UPDATE admin_action SET status='FAILED',updated_at=CURRENT_TIMESTAMP,last_error=? WHERE request_key=?", "HTTP " + ex.getStatusCode().value(), key);
                return new Outcome(null, ex);
            }
        });
        if (result == null) throw new IllegalStateException("La auditoría no terminó.");
        if (result.error() != null) throw result.error();
        return result.response();
    }

    public List<Map<String,Object>> list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Paginación inválida.");
        return jdbc.queryForList("SELECT request_key AS \"requestKey\",actor_user_id AS \"actorUserId\",resource,command,status,created_at AS \"createdAt\",updated_at AS \"updatedAt\",last_error AS \"lastError\" FROM admin_action ORDER BY created_at DESC LIMIT ? OFFSET ?", size, Math.multiplyExact(page, size));
    }

    private JsonNode parse(String value) {
        try { return mapper.readTree(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Auditoría almacenada inválida.", ex); }
    }

    private record Outcome(JsonNode response, ResponseStatusException error) {}
}
