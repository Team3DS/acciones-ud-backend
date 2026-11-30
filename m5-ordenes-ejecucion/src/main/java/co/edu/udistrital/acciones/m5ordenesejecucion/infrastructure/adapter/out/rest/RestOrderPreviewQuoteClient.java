package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OrderPreviewQuotePort;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.RestClientConfig;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;

@Component
public class RestOrderPreviewQuoteClient implements OrderPreviewQuotePort {
    private final RestTemplate http;
    private final String baseUrl;

    public RestOrderPreviewQuoteClient(
            @Qualifier(RestClientConfig.REST_TEMPLATE_INTERNO) RestTemplate http,
            @Value("${app.m4-client.base-url:http://m4-datos-mercado:8084}") String baseUrl) {
        this.http = http;
        this.baseUrl = baseUrl;
    }

    @Override
    public Quote latest(String symbol) {
        Payload response;
        try {
            response = http.getForObject(baseUrl + "/api/v1/quotes/{symbol}", Payload.class, symbol);
        } catch (RestClientException unavailable) {
            throw unavailable();
        }
        if (response == null || !symbol.equals(response.symbol()) || response.price() == null
                || response.price().signum() <= 0 || response.timestamp() == null
                || response.source() == null || response.source().isBlank()) {
            throw unavailable();
        }
        return new Quote(response.symbol(), response.price(), response.timestamp(), response.source());
    }

    private ProteccionOrdenException unavailable() {
        return new ProteccionOrdenException(503, "QUOTE_UNAVAILABLE", "No pudimos obtener una cotización verificable");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Payload(String symbol, BigDecimal price, Instant timestamp, String source) {}
}
