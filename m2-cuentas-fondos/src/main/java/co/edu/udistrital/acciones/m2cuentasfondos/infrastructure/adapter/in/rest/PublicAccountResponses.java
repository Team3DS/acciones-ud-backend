package co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.adapter.in.rest;

import java.math.BigDecimal;
import java.time.Instant;

/** Client-facing ledger views contain no internal user or ledger identifiers. */
public final class PublicAccountResponses {
    private PublicAccountResponses() {}
    public record Balance(String accountId, BigDecimal available, BigDecimal reserved, BigDecimal total, String currency) {}
    public record Movement(String movementId, String type, BigDecimal amount, BigDecimal balanceAfter,
                           String description, Instant createdAt) {}
    public record Funding(String movementId, String accountId, BigDecimal amount, BigDecimal available,
                          BigDecimal reserved, BigDecimal total, String currency, Instant createdAt) {}
}
