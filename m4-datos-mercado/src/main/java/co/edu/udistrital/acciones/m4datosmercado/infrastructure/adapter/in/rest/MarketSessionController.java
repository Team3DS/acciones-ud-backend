package co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m4datosmercado.application.port.out.MarketCalendarPort;
import org.springframework.web.bind.annotation.*;
import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/api/v1/market/session")
public class MarketSessionController {
    private final MarketCalendarPort calendar;
    public MarketSessionController(MarketCalendarPort calendar) { this.calendar = calendar; }

    @GetMapping
    public MarketCalendarPort.Session next(@RequestParam String market, @RequestParam(required = false) Instant at) {
        Instant now = Instant.now();
        Instant instant = at == null ? now : at;
        if (Duration.between(now, instant).abs().compareTo(Duration.ofDays(366)) > 0) {
            throw new IllegalArgumentException("El instante debe estar dentro de un año del día actual.");
        }
        return calendar.proximaSesion(market, instant);
    }
}
