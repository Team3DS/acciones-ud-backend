package co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m4datosmercado.application.port.out.AlpacaMarketDataPort;
import co.edu.udistrital.acciones.m4datosmercado.domain.Cotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.HistoricoCotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class AlpacaMarketDataAdapter implements AlpacaMarketDataPort {

    private static final int PAGE_SIZE = 10000;
    private static final int MAX_BARS = 50000;

    private final WebClient webClient;
    private final String apiKey;
    private final String apiSecret;
    private final String dataFeed;
    /** Límite de espera por llamada. Reemplaza a @TimeLimiter, que solo aplica a métodos asíncronos. */
    private final Duration timeout;

    public AlpacaMarketDataAdapter(WebClient.Builder builder,
                                   @Value("${app.alpaca.base-url}") String baseUrl,
                                   @Value("${app.alpaca.api-key}") String apiKey,
                                   @Value("${app.alpaca.api-secret}") String apiSecret,
                                   @Value("${app.alpaca.data-feed}") String dataFeed,
                                   @Value("${app.alpaca.timeout-seconds:5}") long timeoutSeconds) {
        this.webClient = builder.baseUrl(baseUrl)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(8 * 1024 * 1024)).build();
        this.apiKey = apiKey;
        this.apiSecret = apiSecret;
        this.dataFeed = dataFeed;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    @Override
    @CircuitBreaker(name = "alpaca", fallbackMethod = "obtenerCotizacionFallback")
    @Retry(name = "alpaca")
    public Cotizacion obtenerCotizacion(String symbol) {
        return parseSnapshot(obtenerSnapshots(List.of(symbol)), symbol);
    }

    @Override
    @CircuitBreaker(name = "alpaca", fallbackMethod = "obtenerCotizacionesFallback")
    @Retry(name = "alpaca")
    public List<Cotizacion> obtenerCotizaciones(List<String> symbols) {
        Map<String, Object> response = obtenerSnapshots(symbols);
        return symbols.stream().map(symbol -> parseSnapshot(response, symbol)).toList();
    }

    private Map<String, Object> obtenerSnapshots(List<String> symbols) {
        // /quotes/latest solo contiene bid/ask: no es el último precio negociado ni
        // incluye OHLC, volumen o cierre anterior para calcular la variación diaria.
        Map<String, Object> response = webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/v2/stocks/snapshots")
                        .queryParam("symbols", String.join(",", symbols))
                        .queryParam("feed", dataFeed)
                        .build())
                .header("APCA-API-KEY-ID", apiKey)
                .header("APCA-API-SECRET-KEY", apiSecret)
                .retrieve()
                .bodyToMono(Map.class)
                .onErrorMap(WebClientResponseException.class, ex -> new RuntimeException("Error Alpaca snapshot: HTTP " + ex.getStatusCode().value(), ex))
                .timeout(timeout)
                .block();

        return response;
    }

    @Override
    @CircuitBreaker(name = "alpaca", fallbackMethod = "obtenerHistoricoFallback")
    @Retry(name = "alpaca")
    public List<HistoricoCotizacion> obtenerHistorico(String symbol, Instant from, Instant to, Intervalo intervalo) {
        String timeframe = mapIntervalo(intervalo);
        String start = formatAlpacaTime(from);
        String end = formatAlpacaTime(to);

        List<HistoricoCotizacion> result = new ArrayList<>();
        Set<String> requestedPages = new HashSet<>();
        String pageToken = null;
        do {
            String currentPage = pageToken;
            Map<String, Object> response = webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/v2/stocks/{symbol}/bars")
                        .queryParam("timeframe", timeframe)
                        .queryParam("start", start)
                        .queryParam("end", end)
                        .queryParam("feed", dataFeed)
                        .queryParam("limit", PAGE_SIZE)
                        .queryParam("sort", "asc")
                        .queryParamIfPresent("page_token", java.util.Optional.ofNullable(currentPage))
                        .build(symbol))
                .header("APCA-API-KEY-ID", apiKey)
                .header("APCA-API-SECRET-KEY", apiSecret)
                .retrieve()
                .bodyToMono(Map.class)
                .onErrorMap(WebClientResponseException.class, ex -> new RuntimeException("Error Alpaca histórico: HTTP " + ex.getStatusCode().value(), ex))
                .timeout(timeout)
                .block();

            result.addAll(parseBars(response, symbol, intervalo));
            pageToken = response.get("next_page_token") instanceof String token && !token.isBlank() ? token : null;
            if (result.size() > MAX_BARS || (result.size() == MAX_BARS && pageToken != null)) {
                throw new IllegalArgumentException("El histórico supera 50.000 velas; selecciona un intervalo mayor o un rango menor");
            }
            if (pageToken != null && !requestedPages.add(pageToken)) {
                throw new IllegalStateException("Alpaca repitió una página del histórico");
            }
            if (requestedPages.size() > 20) {
                throw new IllegalStateException("Alpaca excedió el límite de páginas del histórico");
            }
        } while (pageToken != null);
        return result.stream().sorted(Comparator.comparing(HistoricoCotizacion::getTimestamp)).toList();
    }

    private Cotizacion parseSnapshot(Map<String, Object> response, String symbol) {
        Map<String, Object> snapshot = child(response, symbol);
        Map<String, Object> trade = child(snapshot, "latestTrade");
        Map<String, Object> quote = child(snapshot, "latestQuote");
        Map<String, Object> daily = child(snapshot, "dailyBar");
        Map<String, Object> previous = child(snapshot, "prevDailyBar");
        BigDecimal price = positiveDecimal(trade.get("p"));
        Object timestamp = trade.get("t");
        if (price == null) {
            price = positiveDecimal(daily.get("c"));
            timestamp = daily.get("t");
        }
        if (price == null || timestamp == null) {
            throw new IllegalStateException("Alpaca no devolvió un precio negociado para " + symbol);
        }
        BigDecimal prevClose = positiveDecimal(previous.get("c"));
        BigDecimal change = prevClose != null ? price.subtract(prevClose) : null;
        BigDecimal changePct = prevClose != null
                ? change.multiply(BigDecimal.valueOf(100)).divide(prevClose, 4, RoundingMode.HALF_UP) : null;
        Long volume = daily.get("v") instanceof Number number ? number.longValue() : null;
        return new Cotizacion(symbol, price, change, changePct, volume, Instant.parse(timestamp.toString()),
                positiveDecimal(quote.get("bp")), positiveDecimal(quote.get("ap")),
                decimal(daily.get("h")), decimal(daily.get("l")), decimal(daily.get("o")), prevClose,
                null, null, "Alpaca · " + dataFeed.toUpperCase(java.util.Locale.ROOT));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> child(Map<String, Object> parent, String name) {
        return parent != null && parent.get(name) instanceof Map<?, ?> value ? (Map<String, Object>) value : Map.of();
    }

    private BigDecimal decimal(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }

    private BigDecimal positiveDecimal(Object value) {
        BigDecimal parsed = decimal(value);
        return parsed != null && parsed.signum() > 0 ? parsed : null;
    }

    private List<HistoricoCotizacion> parseBars(Map<String, Object> response, String symbol, Intervalo intervalo) {
        if (response == null || !response.containsKey("bars")) {
            throw new IllegalStateException("Respuesta de histórico inválida de Alpaca");
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bars = (List<Map<String, Object>>) response.get("bars");

        if (bars == null) {
            return List.of();
        }

        return bars.stream()
                .map(bar -> {
                    Instant timestamp = Instant.parse(bar.get("t").toString());
                    BigDecimal open = new BigDecimal(bar.get("o").toString());
                    BigDecimal high = new BigDecimal(bar.get("h").toString());
                    BigDecimal low = new BigDecimal(bar.get("l").toString());
                    BigDecimal close = new BigDecimal(bar.get("c").toString());
                    Long volume = Long.valueOf(bar.get("v").toString());
                    return new HistoricoCotizacion(symbol, open, high, low, close, volume, timestamp, intervalo);
                })
                .toList();
    }

    private String mapIntervalo(Intervalo intervalo) {
        return switch (intervalo) {
            case M1 -> "1Min";
            case M5 -> "5Min";
            case M15 -> "15Min";
            case H1 -> "1Hour";
            case D1 -> "1Day";
            case ONE_WEEK -> "1Week";
            case ONE_MONTH -> "1Month";
            case THREE_MONTH -> "3Month";
            case ONE_YEAR -> "12Month";
        };
    }

    private String formatAlpacaTime(Instant instant) {
        return instant.atZone(ZoneId.of("UTC")).format(DateTimeFormatter.ISO_INSTANT);
    }

    private Cotizacion obtenerCotizacionFallback(String symbol, Exception ex) {
        throw new RuntimeException("Servicio Alpaca no disponible para " + symbol, ex);
    }

    private List<Cotizacion> obtenerCotizacionesFallback(List<String> symbols, Exception ex) {
        throw new RuntimeException("Servicio Alpaca no disponible", ex);
    }

    private List<HistoricoCotizacion> obtenerHistoricoFallback(String symbol, Instant from, Instant to, Intervalo intervalo, Exception ex) {
        if (ex instanceof IllegalArgumentException invalidRequest) {
            throw invalidRequest;
        }
        throw new RuntimeException("Servicio Alpaca no disponible para histórico", ex);
    }
}
