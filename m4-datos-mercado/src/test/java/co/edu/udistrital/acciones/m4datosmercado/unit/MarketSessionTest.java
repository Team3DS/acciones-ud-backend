package co.edu.udistrital.acciones.m4datosmercado.unit;

import co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.rest.AlpacaMarketCalendarAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

class MarketSessionTest {
    private final AtomicInteger calls = new AtomicInteger();
    private AlpacaMarketCalendarAdapter adapter(String body) {
        var builder = WebClient.builder().exchangeFunction(request -> {
            calls.incrementAndGet();
            assertThat(request.url().getQuery()).contains("start=", "end=");
            return Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", MediaType.APPLICATION_JSON_VALUE).body(body).build());
        });
        return new AlpacaMarketCalendarAdapter(builder, "https://calendar.invalid", "fixture-key", "fixture-secret", 2);
    }

    @Test void currentSessionUsesProviderEarlyCloseAndCachesAcrossMarkets() {
        var calendar = adapter("""
                [{"date":"2026-11-27","open":"09:30","close":"13:00"},
                 {"date":"2026-11-30","open":"09:30","close":"16:00"}]
                """);
        Instant at = Instant.parse("2026-11-27T16:00:00Z");
        var nyse = calendar.proximaSesion("NYSE", at);
        assertThat(nyse.openAt()).isEqualTo(Instant.parse("2026-11-27T14:30:00Z"));
        assertThat(nyse.closeAt()).isEqualTo(Instant.parse("2026-11-27T18:00:00Z"));
        assertThat(calendar.proximaSesion("NASDAQ", at).market()).isEqualTo("NASDAQ");
        assertThat(calls).hasValue(1);
    }

    @Test void atCloseMovesToNextRealSessionAcrossWeekend() {
        var calendar = adapter("""
                [{"date":"2026-11-27","open":"09:30","close":"13:00"},
                 {"date":"2026-11-30","open":"09:30","close":"16:00"}]
                """);
        var session = calendar.proximaSesion("XNAS", Instant.parse("2026-11-27T18:00:00Z"));
        assertThat(session.openAt()).isEqualTo(Instant.parse("2026-11-30T14:30:00Z"));
        assertThat(session.closeAt()).isEqualTo(Instant.parse("2026-11-30T21:00:00Z"));
    }

    @Test void holidayAndDstUseActualCalendarDates() {
        var calendar = adapter("[{\"date\":\"2026-03-09\",\"open\":\"09:30\",\"close\":\"16:00\"}]");
        var session = calendar.proximaSesion("NYSE", Instant.parse("2026-03-08T15:00:00Z"));
        assertThat(session.openAt()).isEqualTo(Instant.parse("2026-03-09T13:30:00Z"));
        assertThat(session.closeAt()).isEqualTo(Instant.parse("2026-03-09T20:00:00Z"));
    }

    @Test void absentOrMalformedCalendarDoesNotInventBusinessDay() {
        assertThatThrownBy(() -> adapter("[]").proximaSesion("NYSE", Instant.parse("2026-11-27T23:00:00Z")))
                .isInstanceOf(ResponseStatusException.class).satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(503));
        assertThatThrownBy(() -> adapter("[{\"date\":\"2026-11-20\",\"open\":\"09:30\",\"close\":\"16:00\"}]")
                .proximaSesion("NYSE", Instant.parse("2026-11-27T23:00:00Z"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> adapter("{}").proximaSesion("NYSE", Instant.parse("2026-11-27T23:00:00Z"))).isInstanceOf(ResponseStatusException.class);
    }

    @Test void unknownMarketNeverCallsProvider() {
        var calendar = adapter("[]");
        assertThatThrownBy(() -> calendar.proximaSesion("BVC", Instant.now())).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }
}
