package co.edu.udistrital.acciones.m6portafolio.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m6portafolio.application.dto.PortafolioResponse;
import co.edu.udistrital.acciones.m6portafolio.application.dto.PosicionResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Personal portfolio responses do not disclose internal identity references. */
public record PublicPortfolioView(List<Position> positions, BigDecimal totalValue, BigDecimal totalCost,
        BigDecimal unrealizedPnl, BigDecimal realizedPnl, String currency, Instant valuedAt, boolean stale) {
    public static PublicPortfolioView from(PortafolioResponse value) {
        return new PublicPortfolioView(value.positions().stream().map(Position::from).toList(), value.totalValue(),
                value.totalCost(), value.unrealizedPnl(), value.realizedPnl(), value.currency(), value.valuedAt(), value.stale());
    }

    public record Position(String symbol, BigDecimal quantity, BigDecimal reservedQuantity, BigDecimal availableQuantity,
            BigDecimal averageCost, BigDecimal currentPrice, BigDecimal marketValue, BigDecimal unrealizedPnl,
            BigDecimal unrealizedPnlPct, BigDecimal realizedPnl, Instant priceTimestamp, boolean stale, String currency) {
        public static Position from(PosicionResponse value) {
            return new Position(value.symbol(), value.quantity(), value.reservedQuantity(), value.availableQuantity(),
                    value.averageCost(), value.currentPrice(), value.marketValue(), value.unrealizedPnl(),
                    value.unrealizedPnlPct(), value.realizedPnl(), value.priceTimestamp(), value.stale(), value.currency());
        }
    }
}
