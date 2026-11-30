package co.edu.udistrital.acciones.m11reportes.infrastructure.rest;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** External report projections never serialize database keys or internal cursors. */
public final class PublicReportView {
    private PublicReportView() {}

    public static Transactions transactions(TransactionReport report) {
        return new Transactions(report.period(), report.currency(), report.operations().stream().map(PublicReportView::execution).toList(), report.totals(), report.generatedAt());
    }

    public static PublicExecution execution(Execution row) {
        return new PublicExecution(reference(row.executionPublicId()), reference(row.orderPublicId()), row.symbol(), row.side(), row.quantity(),
                row.price(), row.gross(), row.commission(), row.net(), row.executedAt(), row.market(), row.sector(), row.commissionMarket(), row.realizedGross());
    }

    public static Pnl pnl(ReportService.PnlReport report) {
        JsonNode portfolio = report.portfolio().deepCopy();
        removeInternalIds(portfolio);
        return new Pnl(report.period(), report.currency(), report.realizedGross(), report.commissions(), report.realizedNetAfterPeriodCommissions(),
                report.pendingRealizedExecutions(), portfolio, report.valuationScope(), report.historicalUnrealizedAvailable());
    }

    private static void removeInternalIds(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (String field : List.of("id", "userId", "positionId", "accountId", "movementId", "orderId", "executionId")) {
                if (object.path(field).isIntegralNumber()) object.remove(field);
            }
        }
        node.elements().forEachRemaining(PublicReportView::removeInternalIds);
    }

    public static UUID reference(UUID reference) {
        if (reference == null || reference.version() != 7 || reference.variant() != 2)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "La referencia pública del reporte no está disponible.");
        return reference;
    }

    public record Transactions(ReportPeriod period, String currency, List<PublicExecution> operations, TransactionReport.Totals totals, Instant generatedAt) {}
    public record PublicExecution(UUID executionId, UUID orderId, String symbol, String side, int quantity, BigDecimal price, BigDecimal gross,
            BigDecimal commission, BigDecimal net, Instant executedAt, String market, String sector, String commissionMarket, BigDecimal realizedGross) {}
    public record Pnl(ReportPeriod period, String currency, BigDecimal realizedGross, BigDecimal commissions, BigDecimal realizedNetAfterPeriodCommissions,
            int pendingRealizedExecutions, JsonNode portfolio, String valuationScope, boolean historicalUnrealizedAvailable) {}
}
