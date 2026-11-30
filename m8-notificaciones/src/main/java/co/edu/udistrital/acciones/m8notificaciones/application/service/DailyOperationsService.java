package co.edu.udistrital.acciones.m8notificaciones.application.service;

import co.edu.udistrital.acciones.m8notificaciones.application.port.out.AvisosRepositoryPort;
import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;
import co.edu.udistrital.acciones.m8notificaciones.domain.Canal;
import co.edu.udistrital.acciones.m8notificaciones.domain.TipoAviso;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.out.ReporteDiarioClient;

import com.fasterxml.jackson.databind.JsonNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

@Service
public class DailyOperationsService {
    private static final Logger LOG = LoggerFactory.getLogger(DailyOperationsService.class);
    private final ReporteDiarioClient source;
    private final AvisosRepositoryPort repository;
    private final NotificacionesService notifications;
    private final JdbcTemplate sql;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final boolean enabled;

    public DailyOperationsService(
            ReporteDiarioClient source,
            AvisosRepositoryPort repository,
            NotificacionesService notifications,
            JdbcTemplate sql,
            PlatformTransactionManager manager,
            Clock clock,
            @Value("${app.reports.daily-enabled:false}") boolean enabled) {
        this.source = source;
        this.repository = repository;
        this.notifications = notifications;
        this.sql = sql;
        this.transaction = new TransactionTemplate(manager);
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "0 0 7-10 * * *", zone = "America/Bogota")
    public void scheduled() {
        if (!enabled) return;
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("America/Bogota")));
        for (int days = 3; days >= 1; days--) {
            try {
                generate(today.minusDays(days));
            } catch (RuntimeException unavailable) {
                LOG.warn("daily_report_source_unavailable date={}", today.minusDays(days));
            }
        }
    }

    public void generate(LocalDate date) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("America/Bogota")));
        if (!date.isBefore(today) || date.isBefore(today.minusDays(7)))
            throw new AvisoException(400, "Día de reporte inválido.");
        long after = 0;
        for (int page = 0; page < 1000; page++) {
            JsonNode response = source.page(date, after);
            long last = after;
            for (JsonNode summary : response.path("content")) {
                if (!summary.path("userId").isIntegralNumber()
                        || !summary.path("userId").canConvertToLong()
                        || summary.path("userId").asLong() <= last) throw invalid();
                long user = summary.path("userId").asLong();
                String message = message(date, summary);
                if (repository.habilitada(user, TipoAviso.REPORTE_DIARIO, Canal.APP)
                        || repository.habilitada(user, TipoAviso.REPORTE_DIARIO, Canal.CORREO)) {
                    transaction.executeWithoutResult(
                            status -> {
                                int created =
                                        sql.update(
                                                "insert into reporte_diario(usuario_id,periodo)"
                                                        + " values (?,?) on conflict do nothing",
                                                user,
                                                java.sql.Date.valueOf(date));
                                if (created == 0) return;
                                UUID event =
                                        UUID.nameUUIDFromBytes(
                                                ("m8.daily:" + user + ":" + date)
                                                        .getBytes(StandardCharsets.UTF_8));
                                long notification =
                                        notifications.crear(
                                                event,
                                                user,
                                                TipoAviso.REPORTE_DIARIO,
                                                "Operaciones del " + date,
                                                message,
                                                null,
                                                null,
                                                null,
                                                null);
                                if (notification > 0)
                                    sql.update(
                                            "update reporte_diario set notificacion_id=? where"
                                                    + " usuario_id=? and periodo=?",
                                            notification,
                                            user,
                                            java.sql.Date.valueOf(date));
                                else
                                    sql.update(
                                            "delete from reporte_diario where usuario_id=? and"
                                                    + " periodo=?",
                                            user,
                                            java.sql.Date.valueOf(date));
                            });
                }
                last = user;
            }
            if (!response.path("hasMore").asBoolean()) return;
            long next = response.path("nextAfterUserId").asLong();
            if (next != last || next <= after) throw invalid();
            after = next;
        }
        throw invalid();
    }

    private String message(LocalDate date, JsonNode summary) {
        if (!date.toString().equals(summary.path("date").asText())
                || !"USD".equals(summary.path("currency").asText())
                || !summary.path("operations").isIntegralNumber()
                || !summary.path("operations").canConvertToInt()
                || summary.path("operations").asInt() < 1
                || !summary.path("gross").isNumber()
                || summary.path("gross").decimalValue().signum() <= 0
                || !summary.path("commissions").isNumber()
                || summary.path("commissions").decimalValue().signum() < 0
                || !summary.path("entries").isArray()
                || summary.path("entries").size()
                        != Math.min(10, summary.path("operations").asInt())) throw invalid();
        StringBuilder text =
                new StringBuilder("Día ")
                        .append(date)
                        .append(" (hora de Bogotá). ")
                        .append(summary.path("operations").asInt())
                        .append(" ejecuciones. Volumen bruto: USD ")
                        .append(summary.path("gross").decimalValue().toPlainString())
                        .append(". Comisiones: USD ")
                        .append(summary.path("commissions").decimalValue().toPlainString())
                        .append(". ");
        java.math.BigDecimal listedGross = java.math.BigDecimal.ZERO;
        java.math.BigDecimal listedCommissions = java.math.BigDecimal.ZERO;
        for (JsonNode entry : summary.path("entries")) {
            if (!entry.path("symbol").asText().matches("[A-Z0-9][A-Z0-9.\\-]{0,19}")
                    || !java.util.Set.of("COMPRA", "VENTA").contains(entry.path("side").asText())
                    || !entry.path("orderId").isIntegralNumber()
                    || !entry.path("orderId").canConvertToLong()
                    || entry.path("orderId").asLong() <= 0
                    || !entry.path("quantity").isIntegralNumber()
                    || !entry.path("quantity").canConvertToInt()
                    || entry.path("quantity").asInt() <= 0
                    || !entry.path("price").isNumber()
                    || entry.path("price").decimalValue().signum() <= 0
                    || !entry.path("commission").isNumber()
                    || entry.path("commission").decimalValue().signum() < 0) throw invalid();
            listedGross =
                    listedGross.add(
                            entry.path("price")
                                    .decimalValue()
                                    .multiply(
                                            java.math.BigDecimal.valueOf(
                                                    entry.path("quantity").asInt()))
                                    .setScale(2, java.math.RoundingMode.HALF_UP));
            listedCommissions = listedCommissions.add(entry.path("commission").decimalValue());
            text.append(publicOrderLabel(entry))
                    .append(": ")
                    .append(entry.path("side").asText())
                    .append(' ')
                    .append(entry.path("symbol").asText())
                    .append(" × ")
                    .append(entry.path("quantity").asInt())
                    .append(" a USD ")
                    .append(entry.path("price").decimalValue().toPlainString())
                    .append("; comisión USD ")
                    .append(entry.path("commission").decimalValue().toPlainString())
                    .append(". ");
        }
        int grossComparison = summary.path("gross").decimalValue().compareTo(listedGross);
        int commissionComparison =
                summary.path("commissions").decimalValue().compareTo(listedCommissions);
        if (grossComparison < 0
                || commissionComparison < 0
                || (summary.path("operations").asInt() <= 10
                        && (grossComparison != 0 || commissionComparison != 0))) throw invalid();
        if (summary.path("operations").asInt() > summary.path("entries").size())
            text.append("Se muestran las primeras 10 ejecuciones. ");
        text.append("Consulta el detalle completo en Reportes de Acciones UD.");
        if (text.length() > 2000) throw invalid();
        return text.toString();
    }

    private AvisoException invalid() {
        return new AvisoException(503, "Resumen diario incompleto en el origen.");
    }

    private String publicOrderLabel(JsonNode entry) {
        JsonNode reference = entry.path("orderPublicId");
        if (reference.isMissingNode() || reference.isNull()) return "Orden solicitada";
        if (!reference.isTextual() || !reference.asText().matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) throw invalid();
        return "Orden #" + reference.asText();
    }
}
