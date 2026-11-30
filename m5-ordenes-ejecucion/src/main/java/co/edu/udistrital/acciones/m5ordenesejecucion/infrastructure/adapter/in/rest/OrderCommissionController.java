package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ConfiguracionComisionRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;

@RestController
public class OrderCommissionController {
    private final ConfiguracionComisionRepositoryPort commissions;

    public OrderCommissionController(ConfiguracionComisionRepositoryPort commissions) {
        this.commissions = commissions;
    }

    @GetMapping("/api/v1/orders/commission")
    public RateResponse get(
            @RequestParam String market, @AuthenticationPrincipal AuthenticatedUser caller) {
        if (caller.esSistema()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (!market.matches("[A-Z0-9_]{1,30}"))
            throw new IllegalArgumentException("Mercado inválido.");
        var rate =
                commissions
                        .findVigentePorMercado(market, Instant.now())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.SERVICE_UNAVAILABLE,
                                                "No hay comisión vigente para este mercado."));
        return new RateResponse(
                market,
                rate.getPorcentaje(),
                rate.getVigenteDesde(),
                rate.getVigenteHasta(),
                "USD");
    }

    public record RateResponse(
            String market,
            BigDecimal rate,
            Instant validFrom,
            Instant validUntil,
            String currency) {}
}
