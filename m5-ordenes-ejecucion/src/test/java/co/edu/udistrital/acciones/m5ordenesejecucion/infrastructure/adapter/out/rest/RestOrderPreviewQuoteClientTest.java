package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RestOrderPreviewQuoteClientTest {
    private MockRestServiceServer server;
    private RestOrderPreviewQuoteClient client;

    @BeforeEach void setup() {
        var http = new RestTemplate(List.of(new MappingJackson2HttpMessageConverter(JsonMapper.builder().addModule(new JavaTimeModule()).build())));
        server = MockRestServiceServer.bindTo(http).build();
        client = new RestOrderPreviewQuoteClient(http, "http://m4");
    }

    @Test void retainsDecimalPrecisionAndAuthoritativeMetadata() {
        server.expect(requestTo("http://m4/api/v1/quotes/AAPL"))
                .andRespond(withSuccess("""
                    {"symbol":"AAPL","price":103.245000000000001,"timestamp":"2026-11-29T20:00:00Z","source":"Alpaca · IEX","bid":103}
                    """, MediaType.APPLICATION_JSON));
        var quote = client.latest("AAPL");
        assertEquals(new BigDecimal("103.245000000000001"), quote.price());
        assertEquals(Instant.parse("2026-11-29T20:00:00Z"), quote.timestamp());
        assertEquals("Alpaca · IEX", quote.source());
        server.verify();
    }

    @ParameterizedTest @ValueSource(strings = {
            "{}", "{\"symbol\":\"AAPL\",\"price\":1}",
            "{\"symbol\":\"AAPL\",\"price\":1,\"timestamp\":\"bad\",\"source\":\"Alpaca\"}",
            "{\"symbol\":\"AAPL\",\"price\":0,\"timestamp\":\"2026-11-29T20:00:00Z\",\"source\":\"Alpaca\"}",
            "{\"symbol\":\"MSFT\",\"price\":1,\"timestamp\":\"2026-11-29T20:00:00Z\",\"source\":\"Alpaca\"}",
            "{\"symbol\":\"AAPL\",\"price\":1,\"timestamp\":\"2026-11-29T20:00:00Z\",\"source\":\" \"}"})
    void unverifiableResponseIsUnavailable(String body) {
        server.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        var error = assertThrows(ProteccionOrdenException.class, () -> client.latest("AAPL"));
        assertEquals(503, error.status());
        assertEquals("QUOTE_UNAVAILABLE", error.code());
        server.verify();
    }

    @Test void upstreamFailureIsNotPresentedAsAQuote() {
        server.expect(anything()).andRespond(withServerError());
        assertEquals("QUOTE_UNAVAILABLE", assertThrows(ProteccionOrdenException.class, () -> client.latest("AAPL")).code());
        server.verify();
    }
}
