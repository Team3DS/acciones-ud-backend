package co.edu.udistrital.acciones.m11reportes.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record TransactionReport(long userId, ReportPeriod period, String currency, List<Execution> operations,
        Totals totals, Instant generatedAt, long snapshotId) {
    public record Totals(int operations, long quantity, BigDecimal gross, BigDecimal commissions, BigDecimal purchases,
            BigDecimal sales, BigDecimal netCashFlow, BigDecimal realizedGross, int pendingRealizedExecutions) {}
}
