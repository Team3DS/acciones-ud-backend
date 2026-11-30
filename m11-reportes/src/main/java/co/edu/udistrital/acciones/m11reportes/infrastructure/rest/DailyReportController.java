package co.edu.udistrital.acciones.m11reportes.infrastructure.rest;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.Execution;
import co.edu.udistrital.acciones.m11reportes.domain.ReportPeriod;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.ReportingSource;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.Caller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import java.math.BigDecimal;

@RestController
public class DailyReportController {
    private final ReportingSource source;
    private final ReportService reports;
    private final Clock clock;
    public DailyReportController(ReportingSource source, ReportService reports, Clock clock) {
        this.source = source;
        this.reports = reports;
        this.clock = clock;
    }

    @GetMapping("/internal/reports/daily")
    public Page summaries(@RequestParam LocalDate date, @RequestParam(defaultValue = "0") long afterUserId,
            @RequestParam(defaultValue = "100") int size, @AuthenticationPrincipal Caller caller) {
        caller.requireService("m8-notificaciones", 900000008L);
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("America/Bogota")));
        if (!date.isBefore(today) || date.isBefore(today.minusDays(7)) || afterUserId < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Periodo o paginación inválidos");
        }
        var data = source.transactions(null, ReportPeriod.dates(date.toString(), date.toString(), "America/Bogota", clock));
        Map<Long, List<Execution>> groups = new TreeMap<>();
        for (Execution execution : data.rows()) {
            if (execution.userId() > afterUserId) groups.computeIfAbsent(execution.userId(), id -> new ArrayList<>()).add(execution);
        }
        var content = groups.entrySet().stream().limit(size).map(entry -> {
            var total = reports.totals(entry.getValue());
            var entries = entry.getValue().stream().sorted(Comparator.comparing(Execution::executedAt).thenComparingLong(Execution::executionId))
                    .limit(10).map(row -> new Entry(row.orderId(), row.symbol(), row.side(), row.quantity(), row.price(), row.commission(), row.orderPublicId())).toList();
            return new Summary(entry.getKey(), date, "USD", total.operations(), total.gross(), total.commissions(), entries);
        }).toList();
        long next = content.isEmpty() ? afterUserId : content.getLast().userId();
        return new Page(content, next, groups.size() > size, data.snapshotId());
    }

    public record Entry(long orderId, String symbol, String side, int quantity, BigDecimal price, BigDecimal commission, UUID orderPublicId) {}
    public record Summary(long userId, LocalDate date, String currency, int operations, BigDecimal gross, BigDecimal commissions, List<Entry> entries) {}
    public record Page(List<Summary> content, long nextAfterUserId, boolean hasMore, Long snapshotId) {}
}
