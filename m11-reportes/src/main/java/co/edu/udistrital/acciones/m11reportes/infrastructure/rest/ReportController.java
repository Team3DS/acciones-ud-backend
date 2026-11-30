package co.edu.udistrital.acciones.m11reportes.infrastructure.rest;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.export.ReportExporter;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.Caller;
import java.time.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class ReportController {
    private final ReportService reports;
    private final ReportExporter exporter;
    private final Clock clock;
    public ReportController(ReportService reports,ReportExporter exporter,Clock clock) { this.reports=reports;this.exporter=exporter;this.clock=clock; }

    @GetMapping("/api/v1/reports/transactions")
    public ResponseEntity<?> transactions(@RequestParam(required=false) String from,@RequestParam(required=false) String to,
            @RequestParam(defaultValue="America/Bogota") String zone,@RequestParam(defaultValue="json") String format,
            @RequestParam(required=false) String symbol,@RequestParam(required=false) String market,@RequestParam(required=false) String sector,
            @AuthenticationPrincipal Caller caller) {
        caller.requireUser();
        validateFilter(symbol);validateFilter(market);validateFilter(sector);
        if(!java.util.Set.of("json","csv","pdf").contains(format))throw new IllegalArgumentException("Formato permitido: json, csv o pdf.");
        var report=reports.transactions(caller.userId(),ReportPeriod.dates(from,to,zone,clock),symbol,market,sector);
        if("json".equals(format))return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(PublicReportView.transactions(report));
        byte[] body="pdf".equals(format)?exporter.pdf(report):exporter.csv(report);
        MediaType type="pdf".equals(format)?MediaType.APPLICATION_PDF:new MediaType("text","csv",java.nio.charset.StandardCharsets.UTF_8);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"operaciones-"+report.period().from()+"-"+report.period().to()+"."+format+"\"").body(body);
    }

    @GetMapping("/api/v1/reports/pnl")
    public PublicReportView.Pnl pnl(@RequestParam(required=false) String from,@RequestParam(required=false) String to,
            @RequestParam(defaultValue="America/Bogota") String zone,@AuthenticationPrincipal Caller caller) {
        caller.requireUser();return PublicReportView.pnl(reports.pnl(caller.userId(),ReportPeriod.dates(from,to,zone,clock)));
    }

    @GetMapping({"/api/v1/reports/dashboard","/api/v1/directivo/dashboard"})
    @PreAuthorize("hasAnyRole('DIRECTIVO','ADMINISTRADOR','ADMIN') and !hasRole('SISTEMA')")
    public ReportService.Dashboard dashboard(@RequestParam(required=false) String from,@RequestParam(required=false) String to,
            @RequestParam(defaultValue="America/Bogota") String zone) { return reports.dashboard(ReportPeriod.dates(from,to,zone,clock)); }

    @GetMapping("/internal/reports/users/{userId}/monthly")
    public ReportService.MonthlyReport monthly(@PathVariable long userId,@RequestParam String month,
            @RequestParam(defaultValue="America/Bogota") String zone,@AuthenticationPrincipal Caller caller) {
        caller.requireService("m8-notificaciones",900000008L);
        if(userId<1)throw new IllegalArgumentException("Usuario inválido.");
        return reports.monthly(userId,YearMonth.parse(month),zone);
    }

    private void validateFilter(String value) { if(value!=null && !value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,29}"))throw new IllegalArgumentException("Filtro inválido."); }
}
