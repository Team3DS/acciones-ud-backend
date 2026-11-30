package co.edu.udistrital.acciones.m10suscripcionespagos.infrastructure.publicid;

import co.edu.udistrital.acciones.m10suscripcionespagos.domain.EstadoRecibo;
import co.edu.udistrital.acciones.m10suscripcionespagos.domain.EstadoSuscripcion;
import co.edu.udistrital.acciones.m10suscripcionespagos.domain.IntervaloPlan;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Browser contracts deliberately omit internal keys and provider references. */
public final class PublicBillingResponses {
    private PublicBillingResponses() {}

    @Schema(name = "CheckoutResponse")
    public record Checkout(UUID sessionId, String checkoutUrl, Instant expiresAt) {}

    @Schema(name = "MiSuscripcionResponse")
    public record Mine(boolean premium, Instant validUntil, Subscription subscription) {}

    @Schema(name = "SuscripcionResponse")
    public record Subscription(UUID id, String plan, IntervaloPlan interval, BigDecimal amount, String currency,
            EstadoSuscripcion status, Instant currentPeriodStart, Instant currentPeriodEnd,
            boolean cancelAtPeriodEnd, Instant canceledAt, Instant endedAt) {}

    @Schema(name = "ReciboResponse")
    public record Invoice(UUID id, String number, BigDecimal amount, String currency, EstadoRecibo status,
            Instant periodStart, Instant periodEnd, Instant issuedAt, Instant paidAt, int attempt,
            String receiptUrl, String pdfUrl) {}
}
