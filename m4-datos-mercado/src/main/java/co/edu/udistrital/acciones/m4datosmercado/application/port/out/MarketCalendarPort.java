package co.edu.udistrital.acciones.m4datosmercado.application.port.out;

import co.edu.udistrital.acciones.m4datosmercado.domain.EstadoMercado;

import java.time.Instant;

/** Calendario real de sesiones; no sustituye festivos por un horario semanal. */
public interface MarketCalendarPort {
    EstadoMercado obtenerEstado(String mercado, Instant instant);

    default Session proximaSesion(String mercado, Instant instant) {
        throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "El calendario de sesiones no está disponible.");
    }

    record Session(String market, Instant openAt, Instant closeAt) {}
}
