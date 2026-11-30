package co.edu.udistrital.acciones.m10suscripcionespagos.infrastructure.publicid;

import co.edu.udistrital.acciones.m10suscripcionespagos.application.dto.MiSuscripcionResponse;
import co.edu.udistrital.acciones.m10suscripcionespagos.application.dto.ReciboResponse;
import co.edu.udistrital.acciones.m10suscripcionespagos.application.dto.SuscripcionResponse;
import co.edu.udistrital.acciones.m10suscripcionespagos.application.exception.RecursoNoEncontradoException;
import co.edu.udistrital.acciones.m10suscripcionespagos.domain.SesionCheckout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class PublicBillingIds {
    private final JdbcTemplate sql;

    public PublicBillingIds(JdbcTemplate sql) {
        this.sql = sql;
    }

    /** Resolve ownership before a cancellation or plan change can reach Stripe. */
    public long ownedSubscription(String reference, long owner) {
        List<Long> keys = sql.queryForList("SELECT id FROM suscripcion WHERE public_id=? AND user_id=?",
                Long.class, parse(reference), owner);
        if (keys.isEmpty()) throw missing();
        return keys.getFirst();
    }

    public PublicBillingResponses.Checkout checkout(SesionCheckout session, long owner) {
        UUID reference = one(sql.queryForList("SELECT public_id FROM sesion_checkout WHERE id=? AND user_id=?",
                UUID.class, session.getId(), owner));
        return new PublicBillingResponses.Checkout(reference, session.getUrl(), session.getExpiraEn());
    }

    public PublicBillingResponses.Mine mine(MiSuscripcionResponse response, long owner) {
        return new PublicBillingResponses.Mine(response.premium(), response.validUntil(),
                response.subscription() == null ? null : subscription(response.subscription(), owner));
    }

    public PublicBillingResponses.Subscription subscription(SuscripcionResponse response, long owner) {
        UUID reference = one(sql.queryForList("SELECT public_id FROM suscripcion WHERE id=? AND user_id=?",
                UUID.class, response.id(), owner));
        return new PublicBillingResponses.Subscription(reference, response.plan(), response.interval(), response.amount(),
                response.currency(), response.status(), response.currentPeriodStart(), response.currentPeriodEnd(),
                response.cancelAtPeriodEnd(), response.canceledAt(), response.endedAt());
    }

    public PublicBillingResponses.Invoice invoice(ReciboResponse response, long owner) {
        UUID reference = one(sql.queryForList("""
                SELECT r.public_id FROM recibo r JOIN suscripcion s ON s.id=r.suscripcion_id
                WHERE r.id=? AND s.user_id=?
                """, UUID.class, response.id(), owner));
        return new PublicBillingResponses.Invoice(reference, response.number(), response.amount(), response.currency(),
                response.status(), response.periodStart(), response.periodEnd(), response.issuedAt(), response.paidAt(),
                response.attempt(), response.receiptUrl(), response.pdfUrl());
    }

    private static UUID parse(String reference) {
        if (reference == null || !reference.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) throw missing();
        return UUID.fromString(reference);
    }

    private static UUID one(List<UUID> references) {
        if (references.isEmpty() || references.getFirst() == null) throw missing();
        return references.getFirst();
    }

    private static RecursoNoEncontradoException missing() {
        return new RecursoNoEncontradoException("Recurso no encontrado");
    }
}
