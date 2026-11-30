package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid;

import co.edu.udistrital.acciones.m5ordenesejecucion.domain.EjecucionOrden;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Public references are aliases. Numeric keys and ownership remain internal. */
@Component
public class PublicOrderIds {
    private final JdbcTemplate sql;
    private final ObjectMapper json;

    public PublicOrderIds(JdbcTemplate sql, ObjectMapper json) {
        this.sql = sql;
        this.json = json;
    }

    public long ownedOrder(String reference, long owner) {
        var ids = sql.queryForList("SELECT id FROM orden WHERE public_id=? AND usuario_id=?", Long.class, parse(reference), owner);
        if (ids.isEmpty()) throw missing();
        return ids.getFirst();
    }

    public long ownedExecution(String reference, long owner) {
        var ids = sql.queryForList("SELECT e.id FROM ejecucion_orden e JOIN orden o ON o.id=e.orden_id WHERE e.public_id=? AND o.usuario_id=?", Long.class, parse(reference), owner);
        if (ids.isEmpty()) throw missing();
        return ids.getFirst();
    }

    public UUID order(long id) {
        return sql.queryForObject("SELECT public_id FROM orden WHERE id=?", UUID.class, id);
    }

    public UUID execution(long id) {
        return sql.queryForObject("SELECT public_id FROM ejecucion_orden WHERE id=?", UUID.class, id);
    }

    public PublicFill fill(EjecucionOrden execution) {
        return new PublicFill(execution(execution.getId()), order(execution.getOrdenId()), execution.getCantidad(),
                execution.getPrecioEjecucion(), execution.getComision(), execution.getEjecutadaEn(), execution.getRegistradaEn());
    }

    /** Enrich both direct and outbox delivery without changing event IDs or stored payloads. */
    public Map<String, Object> event(Map<String, Object> envelope) {
        Object raw = envelope.get("payload");
        if (!(raw instanceof Map<?, ?> payload) || payload.get("orderId") == null) return envelope;
        long id = Long.parseLong(payload.get("orderId").toString());
        Map<String, Object> body = new LinkedHashMap<>();
        payload.forEach((key, value) -> body.put(key.toString(), value));
        body.put("orderPublicId", order(id).toString());
        Map<String, Object> enriched = new LinkedHashMap<>(envelope);
        enriched.put("payload", body);
        return enriched;
    }

    public byte[] event(String serialized) {
        try {
            Map<String, Object> envelope = json.readerFor(new TypeReference<Map<String, Object>>() {})
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .readValue(serialized);
            return json.writeValueAsBytes(event(envelope));
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("Evento de orden inválido", error);
        }
    }

    public static UUID parse(String reference) {
        if (reference == null || !reference.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) throw missing();
        return UUID.fromString(reference);
    }

    public static String publicText(String text) {
        if (text == null) return null;
        return text.replaceAll("(?iuU)\\b(orden|order|ejecuci[oó]n|execution|reserva|reservation)(?: (?:no encontrada?|de fondos|de posici[oó]n))?(?:\\s*+[:#])?\\s++[0-9]++(?![\\w-])", "$1 indicada");
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado.");
    }

    public record PublicFill(UUID id, UUID ordenId, Integer cantidad, BigDecimal precioEjecucion,
            BigDecimal comision, Instant ejecutadaEn, Instant registradaEn) {}
}
