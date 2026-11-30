package co.edu.udistrital.acciones.m4datosmercado.unit;

import co.edu.udistrital.acciones.m4datosmercado.domain.EstadoMercado;
import co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.rest.AlpacaMarketCalendarAdapter;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AlpacaMarketCalendarAdapterTest {
    private final List<ClientRequest> requests = new ArrayList<>();
    private final AtomicReference<HttpStatus> status = new AtomicReference<>(HttpStatus.OK);
    private final AtomicReference<String> body = new AtomicReference<>("[]");

    private AlpacaMarketCalendarAdapter adapter() {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            requests.add(request);
            return Mono.just(ClientResponse.create(status.get())
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE).body(body.get()).build());
        });
        return new AlpacaMarketCalendarAdapter(builder, "https://paper-api.example.test", "fixture-key", "fixture-secret", 5);
    }

    private void session(String date, String close) {
        body.set("[{\"date\":\"" + date + "\",\"open\":\"09:30\",\"close\":\"" + close
                + "\",\"settlement_date\":\"2026-11-30\"}]");
    }

    @Test
    void thanksgivingIsClosedDuringUsualTradingHours() {
        AlpacaMarketCalendarAdapter adapter = adapter();
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado("NYSE", Instant.parse("2026-11-26T16:00:00Z")));
        assertEquals("/v2/calendar", requests.getFirst().url().getPath());
        assertEquals("start=2026-11-26&end=2026-11-26", requests.getFirst().url().getQuery());
        assertEquals("fixture-key", requests.getFirst().headers().getFirst("APCA-API-KEY-ID"));
        assertEquals("fixture-secret", requests.getFirst().headers().getFirst("APCA-API-SECRET-KEY"));
    }

    @Test
    void earlyCloseAtOnePmIsRespectedAndSameDateUsesCalendarCache() {
        session("2026-11-27", "13:00");
        AlpacaMarketCalendarAdapter adapter = adapter();
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado("NYSE", Instant.parse("2026-11-27T14:29:59Z")));
        assertEquals(EstadoMercado.ABIERTO, adapter.obtenerEstado("NASDAQ", Instant.parse("2026-11-27T14:30:00Z")));
        assertEquals(EstadoMercado.ABIERTO, adapter.obtenerEstado("XNYS", Instant.parse("2026-11-27T17:59:59Z")));
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado("XNAS", Instant.parse("2026-11-27T18:00:00Z")));
        assertEquals(1, requests.size());
    }

    @Test
    void normalSummerSessionUsesNewYorkDaylightSavingTime() {
        session("2026-07-01", "16:00");
        AlpacaMarketCalendarAdapter adapter = adapter();
        assertEquals(EstadoMercado.ABIERTO, adapter.obtenerEstado("all", Instant.parse("2026-07-01T13:30:00Z")));
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado(null, Instant.parse("2026-07-01T20:00:00Z")));
    }

    @Test
    void newYorkDateIsUsedAtUtcMidnightAndNewDateInvalidatesCache() {
        session("2026-11-25", "16:00");
        AlpacaMarketCalendarAdapter adapter = adapter();
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado("NYSE", Instant.parse("2026-11-26T01:00:00Z")));
        assertEquals("start=2026-11-25&end=2026-11-25", requests.getFirst().url().getQuery());
        body.set("[]");
        assertEquals(EstadoMercado.CERRADO, adapter.obtenerEstado("NYSE", Instant.parse("2026-11-26T16:00:00Z")));
        assertEquals(2, requests.size());
        assertEquals("start=2026-11-26&end=2026-11-26", requests.getLast().url().getQuery());
    }

    @Test
    void providerFailureIsExplicitAndNotCachedAsClosedOrOpen() {
        status.set(HttpStatus.UNAUTHORIZED);
        AlpacaMarketCalendarAdapter adapter = adapter();
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> adapter.obtenerEstado("NYSE", Instant.parse("2026-11-27T16:00:00Z")));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
        assertFalse(exception.getReason().contains("fixture"));
        status.set(HttpStatus.OK);
        session("2026-11-27", "13:00");
        assertEquals(EstadoMercado.ABIERTO, adapter.obtenerEstado("NYSE", Instant.parse("2026-11-27T16:00:00Z")));
        assertEquals(2, requests.size());
    }

    @Test
    void wrongCalendarDateIsRejectedRatherThanAssumingMarketOpen() {
        session("2026-11-25", "16:00");
        AlpacaMarketCalendarAdapter adapter = adapter();
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> adapter.obtenerEstado("NYSE", Instant.parse("2026-11-26T16:00:00Z")));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
    }

    @Test
    void incompleteOrMalformedCalendarIsRejected() {
        AlpacaMarketCalendarAdapter adapter = adapter();
        body.set("[{\"date\":\"2026-11-27\",\"open\":\"09:30\"}]");
        assertThrows(ResponseStatusException.class,
                () -> adapter.obtenerEstado("NYSE", Instant.parse("2026-11-27T16:00:00Z")));
        body.set("{}");
        assertThrows(ResponseStatusException.class,
                () -> adapter.obtenerEstado("NYSE", Instant.parse("2026-11-27T16:00:00Z")));
    }

    @Test
    void unsupportedMarketIsRejectedWithoutCallingUsCalendar() {
        AlpacaMarketCalendarAdapter adapter = adapter();
        assertThrows(IllegalArgumentException.class,
                () -> adapter.obtenerEstado("LSE", Instant.parse("2026-11-26T16:00:00Z")));
        assertTrue(requests.isEmpty());
    }
}
