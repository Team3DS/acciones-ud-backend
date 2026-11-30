package co.edu.udistrital.acciones.m4datosmercado.unit;

import co.edu.udistrital.acciones.m4datosmercado.domain.Cotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;
import co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.rest.AlpacaMarketDataAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import com.sun.net.httpserver.HttpServer;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class AlpacaMarketDataAdapterTest {
    private static final Instant FROM = Instant.parse("2026-11-24T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-26T00:00:00Z");
    private final List<ClientRequest> requests = new ArrayList<>();

    private AlpacaMarketDataAdapter adapter(Function<ClientRequest, String> response) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            requests.add(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE).body(response.apply(request)).build());
        });
        return new AlpacaMarketDataAdapter(builder, "https://alpaca.invalid", "key-fixture", "secret-fixture", "iex", 5);
    }

    private String bar(String timestamp, int close) {
        return "{\"t\":\"" + timestamp + "\",\"o\":100,\"h\":120,\"l\":90,\"c\":" + close + ",\"v\":123}";
    }

    @Test
    void sigueNextPageTokenInclusoCuandoLaPaginaEsMenorQueElLimite() {
        AlpacaMarketDataAdapter adapter = adapter(request -> request.url().getQuery().contains("page_token=")
                ? "{\"bars\":[" + bar("2026-11-25T15:01:00Z", 112) + "],\"next_page_token\":null}"
                : "{\"bars\":[" + bar("2026-11-25T15:00:00Z", 111) + "],\"next_page_token\":\"second-page\"}");

        var bars = adapter.obtenerHistorico("AAPL", FROM, TO, Intervalo.M1);

        assertEquals(2, bars.size());
        assertEquals(new BigDecimal("112"), bars.get(1).getClose());
        assertEquals(2, requests.size());
        assertTrue(requests.get(1).url().getQuery().contains("page_token=second-page"));
        assertTrue(requests.get(0).url().getQuery().contains("feed=iex"));
        assertTrue(requests.get(0).url().getQuery().contains("sort=asc"));
        assertEquals("key-fixture", requests.get(0).headers().getFirst("APCA-API-KEY-ID"));
    }

    @Test
    void unAnioSeSolicitaComoDoceMesesPermitidosPorAlpaca() {
        AlpacaMarketDataAdapter adapter = adapter(request -> "{\"bars\":[],\"next_page_token\":null}");
        assertTrue(adapter.obtenerHistorico("AAPL", FROM, TO, Intervalo.ONE_YEAR).isEmpty());
        assertTrue(requests.getFirst().url().getQuery().contains("timeframe=12Month"));
    }

    @Test
    void barrasNulasSonSesionSinOperacionesYRespuestaSinBarsEsError() {
        assertTrue(adapter(request -> "{\"bars\":null,\"next_page_token\":null}")
                .obtenerHistorico("AAPL", FROM, TO, Intervalo.M1).isEmpty());
        assertThrows(IllegalStateException.class, () -> adapter(request -> "{\"unexpected\":true}")
                .obtenerHistorico("AAPL", FROM, TO, Intervalo.M1));
    }

    @Test
    void tokenRepetidoFallaSinEntregarHistoricoParcialNiBucleInfinito() {
        AlpacaMarketDataAdapter adapter = adapter(request -> "{\"bars\":[],\"next_page_token\":\"same\"}");
        assertThrows(IllegalStateException.class, () -> adapter.obtenerHistorico("AAPL", FROM, TO, Intervalo.M1));
        assertEquals(2, requests.size());
    }

    @Test
    void paginaGrandeSuperaElLimitePredeterminadoDelCodecSinTruncar() throws Exception {
        StringBuilder body = new StringBuilder("{\"bars\":[");
        for (int index = 0; index < 6000; index++) {
            if (index > 0) body.append(',');
            body.append(bar(FROM.plusSeconds(index * 60L).toString(), 110));
        }
        body.append("],\"next_page_token\":null}");
        assertTrue(body.length() > 256 * 1024);
        // HTTP real para usar los codecs del builder: un ExchangeFunction falso entrega
        // ClientResponse con sus propios codecs, ajenos a la configuración del adaptador.
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", MediaType.APPLICATION_JSON_VALUE);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var adapter = new AlpacaMarketDataAdapter(WebClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
                    "key-fixture", "secret-fixture", "iex", 5);
            assertEquals(6000, adapter.obtenerHistorico("AAPL", FROM, TO, Intervalo.M1).size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void snapshotUsaOperacionRealYCierreAnteriorEnLugarDelAsk() {
        AlpacaMarketDataAdapter adapter = adapter(request -> """
                {"AAPL":{"latestTrade":{"p":110,"t":"2026-11-25T20:59:00Z"},
                "latestQuote":{"bp":100,"ap":140,"t":"2026-11-25T21:00:00Z"},
                "dailyBar":{"o":101,"h":115,"l":99,"c":110,"v":25000,"t":"2026-11-25T05:00:00Z"},
                "prevDailyBar":{"c":100,"t":"2026-11-24T05:00:00Z"}}}
                """);

        Cotizacion quote = adapter.obtenerCotizacion("AAPL");

        assertEquals("/v2/stocks/snapshots", requests.getFirst().url().getPath());
        assertEquals(new BigDecimal("110"), quote.price());
        assertEquals(new BigDecimal("10"), quote.change());
        assertEquals(new BigDecimal("10.0000"), quote.changePct());
        assertEquals(25000L, quote.volume());
        assertEquals(new BigDecimal("101"), quote.open());
        assertEquals(new BigDecimal("40"), quote.spread());
        assertEquals("Alpaca · IEX", quote.source());
        var response = co.edu.udistrital.acciones.m4datosmercado.application.dto.CotizacionResponse.from(quote);
        assertEquals("Alpaca · IEX", response.source());
        assertEquals(new BigDecimal("40"), response.spread());
        assertNull(response.marketCap());
        assertNull(quote.marketCap());
        assertEquals(Instant.parse("2026-11-25T20:59:00Z"), quote.timestamp());
    }

    @Test
    void sinOperacionUsaCierreDiarioRealYNoInventaVariacionNiFundamentales() {
        AlpacaMarketDataAdapter adapter = adapter(request -> """
                {"AAPL":{"dailyBar":{"c":110,"t":"2026-11-25T05:00:00Z"},"latestQuote":{"ap":999}}}
                """);
        Cotizacion quote = adapter.obtenerCotizaciones(List.of("AAPL")).getFirst();
        assertEquals(new BigDecimal("110"), quote.price());
        assertNull(quote.changePct());
        assertNull(quote.volume());
        assertNull(quote.bid());
        assertNull(quote.spread());
        assertNull(quote.marketCap());
        assertThrows(IllegalStateException.class, () -> adapter(request -> "{\"AAPL\":{\"latestQuote\":{\"ap\":999}}}")
                .obtenerCotizacion("AAPL"));
    }
}
