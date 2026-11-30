package co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m4datosmercado.application.port.out.MarketCalendarPort;
import co.edu.udistrital.acciones.m4datosmercado.domain.EstadoMercado;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * El calendario US de Alpaca incluye festivos y cierres anticipados de NYSE/NASDAQ.
 * Solo informa la sesión regular: no infiere sesiones extendidas ni apertura si falla Alpaca.
 */
@Component
public class AlpacaMarketCalendarAdapter implements MarketCalendarPort {
    private static final ZoneId MARKET_ZONE = ZoneId.of("America/New_York");
    private static final Set<String> US_MARKETS = Set.of("ALL", "NYSE", "NASDAQ", "XNYS", "XNAS");
    private static final ParameterizedTypeReference<List<CalendarDay>> CALENDAR_TYPE =
            new ParameterizedTypeReference<>() {};
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private final WebClient webClient;
    private final Duration timeout;
    private volatile CachedDay cached;
    private volatile CachedRange sessionCache;

    public AlpacaMarketCalendarAdapter(
            WebClient.Builder builder,
            @Value("${app.alpaca.trading-url:https://paper-api.alpaca.markets}") String baseUrl,
            @Value("${app.alpaca.api-key}") String apiKey,
            @Value("${app.alpaca.api-secret}") String apiSecret,
            @Value("${app.alpaca.timeout-seconds:5}") long timeoutSeconds) {
        this.webClient = builder.clone().baseUrl(baseUrl)
                .defaultHeader("APCA-API-KEY-ID", apiKey)
                .defaultHeader("APCA-API-SECRET-KEY", apiSecret).build();
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    @Override
    public EstadoMercado obtenerEstado(String mercado, Instant instant) {
        String code = mercado == null || mercado.isBlank() ? "ALL" : mercado.toUpperCase(Locale.ROOT);
        if (!US_MARKETS.contains(code)) {
            throw new IllegalArgumentException("El calendario de mercado admite NYSE y NASDAQ.");
        }
        LocalDate date = instant.atZone(MARKET_ZONE).toLocalDate();
        List<CalendarDay> days = calendar(date);
        if (days.isEmpty()) return EstadoMercado.CERRADO;
        CalendarDay day = days.getFirst();
        LocalTime time = instant.atZone(MARKET_ZONE).toLocalTime();
        return !time.isBefore(day.open()) && time.isBefore(day.close())
                ? EstadoMercado.ABIERTO : EstadoMercado.CERRADO;
    }

    @Override
    public Session proximaSesion(String mercado, Instant instant) {
        if (instant == null || mercado == null) throw new IllegalArgumentException("Mercado e instante requeridos.");
        String code = switch (mercado.toUpperCase(Locale.ROOT)) {
            case "NYSE", "XNYS" -> "NYSE";
            case "NASDAQ", "XNAS" -> "NASDAQ";
            default -> throw new IllegalArgumentException("El calendario de sesiones admite NYSE y NASDAQ.");
        };
        LocalDate start = instant.atZone(MARKET_ZONE).toLocalDate();
        for (CalendarDay day : sessionDays(start)) {
            Instant open = day.date().atTime(day.open()).atZone(MARKET_ZONE).toInstant();
            Instant close = day.date().atTime(day.close()).atZone(MARKET_ZONE).toInstant();
            if (close.isAfter(instant)) return new Session(code, open, close);
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No se encontró una próxima sesión en el calendario del proveedor.");
    }

    private synchronized List<CalendarDay> sessionDays(LocalDate start) {
        Instant now = Instant.now();
        CachedRange previous = sessionCache;
        if (previous != null && previous.start().equals(start) && now.isBefore(previous.expiresAt())) return previous.days();
        LocalDate end = start.plusDays(30);
        try {
            List<CalendarDay> days = webClient.get().uri(uri -> uri.path("/v2/calendar")
                            .queryParam("start", start).queryParam("end", end).build())
                    .retrieve().bodyToMono(CALENDAR_TYPE).timeout(timeout).block();
            if (days == null || days.size() > 31) throw new IllegalStateException("Calendario inválido.");
            LocalDate last = null;
            for (CalendarDay day : days) {
                if (day == null || day.date() == null || day.open() == null || day.close() == null
                        || day.date().isBefore(start) || day.date().isAfter(end) || !day.open().isBefore(day.close())
                        || last != null && !day.date().isAfter(last)) throw new IllegalStateException("Calendario inválido.");
                last = day.date();
            }
            List<CalendarDay> result = List.copyOf(days);
            sessionCache = new CachedRange(start, result, now.plus(CACHE_TTL));
            return result;
        } catch (RuntimeException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo verificar la próxima sesión con Alpaca.", unavailable);
        }
    }

    /** Solo una fecha en memoria; un cambio de fecha de Nueva York siempre consulta de nuevo. */
    private synchronized List<CalendarDay> calendar(LocalDate date) {
        Instant now = Instant.now();
        CachedDay previous = cached;
        if (previous != null && previous.date().equals(date) && now.isBefore(previous.expiresAt())) {
            return previous.days();
        }
        try {
            List<CalendarDay> days = webClient.get()
                    .uri(uri -> uri.path("/v2/calendar").queryParam("start", date)
                            .queryParam("end", date).build())
                    .retrieve().bodyToMono(CALENDAR_TYPE).timeout(timeout).block();
            if (days == null || days.size() > 1 || days.stream().anyMatch(day ->
                    day.date() == null || !date.equals(day.date()) || day.open() == null
                            || day.close() == null || !day.open().isBefore(day.close()))) {
                throw new IllegalStateException("Calendario de Alpaca inválido.");
            }
            List<CalendarDay> result = List.copyOf(days);
            cached = new CachedDay(date, result, now.plus(CACHE_TTL));
            return result;
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo verificar el calendario de mercado con Alpaca.", ex);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CalendarDay(LocalDate date, LocalTime open, LocalTime close) {}
    private record CachedDay(LocalDate date, List<CalendarDay> days, Instant expiresAt) {}
    private record CachedRange(LocalDate start, List<CalendarDay> days, Instant expiresAt) {}
}
