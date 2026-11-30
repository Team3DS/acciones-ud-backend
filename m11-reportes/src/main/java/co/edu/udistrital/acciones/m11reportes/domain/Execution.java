package co.edu.udistrital.acciones.m11reportes.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Execution(long executionId, long orderId, long userId, String symbol, String side,
        int quantity, BigDecimal price, BigDecimal gross, BigDecimal commission, BigDecimal net,
        Instant executedAt, String market, String sector, String commissionMarket, BigDecimal realizedGross,
        UUID executionPublicId, UUID orderPublicId) {
    public Execution(long executionId, long orderId, long userId, String symbol, String side, int quantity, BigDecimal price,
            BigDecimal gross, BigDecimal commission, BigDecimal net, Instant executedAt, String market, String sector,
            String commissionMarket, BigDecimal realizedGross) {
        this(executionId, orderId, userId, symbol, side, quantity, price, gross, commission, net, executedAt, market, sector, commissionMarket, realizedGross, null, null);
    }
}
