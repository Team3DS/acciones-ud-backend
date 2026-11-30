package co.edu.udistrital.acciones.m8notificaciones.infrastructure.publicid;

import co.edu.udistrital.acciones.m8notificaciones.application.service.NotificacionesService;
import co.edu.udistrital.acciones.m8notificaciones.domain.AlertaPrecio;
import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;
import co.edu.udistrital.acciones.m8notificaciones.domain.CondicionPrecio;
import co.edu.udistrital.acciones.m8notificaciones.domain.Notificacion;
import co.edu.udistrital.acciones.m8notificaciones.domain.TipoAviso;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class PublicNotificationIds {
    private final JdbcTemplate sql;

    public PublicNotificationIds(JdbcTemplate sql) { this.sql = sql; }

    public long notification(String reference, long owner) {
        var ids = sql.queryForList("SELECT id FROM notificacion WHERE public_id=? AND usuario_id=?", Long.class, parse(reference), owner);
        if (ids.isEmpty()) throw new AvisoException(404, "Notificación no encontrada.");
        return ids.getFirst();
    }

    public long alert(String reference, long owner) {
        var ids = sql.queryForList("SELECT id FROM alerta_precio WHERE public_id=? AND usuario_id=?", Long.class, parse(reference), owner);
        if (ids.isEmpty()) throw new AvisoException(404, "Alerta no encontrada.");
        return ids.getFirst();
    }

    public UUID order(long owner, Long order) {
        if (order == null) return null;
        var references = sql.queryForList("SELECT public_id FROM order_public_reference WHERE user_id=? AND order_id=?", UUID.class, owner, order);
        return references.isEmpty() ? null : references.getFirst();
    }

    public void rememberOrder(long owner, long order, String reference) {
        UUID uuid = parse(reference);
        int accepted = sql.update("""
                INSERT INTO order_public_reference(user_id,order_id,public_id) VALUES(?,?,?)
                ON CONFLICT(user_id,order_id) DO UPDATE SET public_id=EXCLUDED.public_id
                WHERE order_public_reference.public_id=EXCLUDED.public_id
                """, owner, order, uuid);
        if (accepted != 1) throw new AvisoException(400, "Referencia de orden inconsistente.");
    }

    public PublicPage page(NotificacionesService.Pagina page) {
        return new PublicPage(page.content().stream().map(this::notice).toList(), page.total(), page.page(), page.size());
    }

    public PublicNotice notice(Notificacion value) {
        UUID id = sql.queryForObject("SELECT public_id FROM notificacion WHERE id=? AND usuario_id=?", UUID.class, value.id(), value.userId());
        UUID order = order(value.userId(), value.orderId());
        String message = value.orderId() == null ? text(value.userId(), value.message())
                : value.title() + (order == null ? " de tu orden" : " de la orden " + order) + ". Consulta el detalle en Acciones UD.";
        return new PublicNotice(id, value.type(), value.title(), message, order, value.market(), value.createdAt(), value.readAt());
    }

    /** Historical daily reports may contain several numeric order labels without an order FK. */
    public String text(long owner, String text) {
        if (text == null) return null;
        var matcher = java.util.regex.Pattern.compile("(?iuU)\\borden\\s*+(?:#\\s*+)?([0-9]{1,19}+)(?![\\w-])").matcher(text);
        var sanitized = new StringBuilder();
        while (matcher.find()) {
            UUID reference = null;
            try { reference = order(owner, Long.parseLong(matcher.group(1))); }
            catch (NumberFormatException ignored) { /* An unresolvable legacy label stays generic. */ }
            matcher.appendReplacement(sanitized, java.util.regex.Matcher.quoteReplacement(reference == null ? "Orden solicitada" : "Orden #" + reference));
        }
        matcher.appendTail(sanitized);
        return sanitized.toString();
    }

    public PublicAlert alert(AlertaPrecio value) {
        UUID id = sql.queryForObject("SELECT public_id FROM alerta_precio WHERE id=? AND usuario_id=?", UUID.class, value.id(), value.userId());
        return new PublicAlert(id, value.symbol(), value.condition(), value.targetPrice(), value.active(), value.createdAt(), value.triggeredAt());
    }

    private static UUID parse(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) throw new AvisoException(404, "Recurso no encontrado.");
        return UUID.fromString(value);
    }

    public record PublicPage(List<PublicNotice> content, long total, int page, int size) {}
    public record PublicNotice(UUID id, TipoAviso type, String title, String message, UUID orderId,
            String market, Instant createdAt, Instant readAt) {}
    public record PublicAlert(UUID id, String symbol, CondicionPrecio condition, BigDecimal targetPrice,
            boolean active, Instant createdAt, Instant triggeredAt) {}
}
