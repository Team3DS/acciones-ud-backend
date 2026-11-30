package co.edu.udistrital.acciones.m11reportes.domain;

import java.time.*;
import java.time.temporal.ChronoUnit;

public record ReportPeriod(LocalDate from, LocalDate to, String zoneId, Instant fromInclusive, Instant toExclusive) {
    public static ReportPeriod dates(String from, String to, String zone, Clock clock) {
        ZoneId id = ZoneId.of(zone);
        LocalDate end = to == null ? LocalDate.now(clock.withZone(id)) : LocalDate.parse(to);
        LocalDate start = from == null ? end.minusDays(29) : LocalDate.parse(from);
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) > 365) throw new IllegalArgumentException("El periodo admite entre uno y 366 días.");
        return new ReportPeriod(start, end, id.getId(), start.atStartOfDay(id).toInstant(), end.plusDays(1).atStartOfDay(id).toInstant());
    }

    public static ReportPeriod month(YearMonth month, String zone, Clock clock) {
        if (!month.isBefore(YearMonth.now(clock.withZone(ZoneId.of(zone))))) throw new IllegalArgumentException("El reporte mensual requiere un mes cerrado.");
        return dates(month.atDay(1).toString(), month.atEndOfMonth().toString(), zone, clock);
    }

    public ReportPeriod previous() {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        return dates(from.minusDays(days).toString(), from.minusDays(1).toString(), zoneId, Clock.systemUTC());
    }
}
