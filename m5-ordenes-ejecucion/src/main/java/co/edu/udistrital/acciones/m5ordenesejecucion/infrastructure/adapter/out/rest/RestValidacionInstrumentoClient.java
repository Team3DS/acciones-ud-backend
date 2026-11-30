package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ValidacionInstrumentoPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.RestClientConfig;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

import java.util.Locale;

@Component
public class RestValidacionInstrumentoClient implements ValidacionInstrumentoPort {
    private final RestTemplate http;
    private final String catalog;

    public RestValidacionInstrumentoClient(
            @Qualifier(RestClientConfig.REST_TEMPLATE_INTERNO) RestTemplate http,
            @Value("${app.m3-client.base-url:${M3_BASE_URL:http://m3-catalogo-mercados:8083}}")
                    String catalog) {
        this.http = http;
        this.catalog = catalog;
    }

    @Override
    public Instrumento validar(String ticker) {
        String symbol = ticker == null ? "" : ticker.strip().toUpperCase(Locale.ROOT);
        if (!symbol.matches("[A-Z0-9][A-Z0-9.-]{0,19}"))
            throw new ProteccionOrdenException(
                    422, "INVALID_SYMBOL", "El símbolo de la acción no es válido");
        JsonNode response;
        try {
            response =
                    http.getForObject(
                            catalog + "/api/v1/instruments/{symbol}/validation",
                            JsonNode.class,
                            symbol);
        } catch (RestClientException ex) {
            throw unavailable();
        }
        if (response == null
                || !symbol.equals(response.path("symbol").asText())
                || !response.path("valid").isBoolean()
                || !response.path("reason").isTextual()) throw unavailable();
        String reason = response.get("reason").asText();
        if (!response.get("valid").booleanValue()) {
            String message =
                    switch (reason) {
                        case "NO_ENCONTRADO" -> "La acción no existe en el catálogo";
                        case "SIMBOLO_AMBIGUO" ->
                                "El símbolo pertenece a más de un mercado y no puede operarse sin"
                                    + " identificarlo";
                        case "MERCADO_DESHABILITADO" ->
                                "El mercado de esta acción está deshabilitado";
                        case "ACCION_DESHABILITADA" -> "Esta acción está deshabilitada para operar";
                        case "RESTRICCION_TEMPORAL" ->
                                "Existe una restricción temporal vigente para la acción o el"
                                    + " mercado";
                        default -> null;
                    };
            if (message == null) throw unavailable();
            throw new ProteccionOrdenException(
                    "NO_ENCONTRADO".equals(reason)
                            ? 404
                            : "SIMBOLO_AMBIGUO".equals(reason) ? 409 : 422,
                    "INSTRUMENT_" + reason,
                    message);
        }
        JsonNode instrument = response.path("instrument"), market = instrument.path("market");
        if (!"HABILITADO".equals(reason)
                || !instrument.path("id").isIntegralNumber()
                || !instrument.get("id").canConvertToLong()
                || instrument.get("id").longValue() < 1
                || !symbol.equals(instrument.path("symbol").asText())
                || !instrument.path("enabled").isBoolean()
                || !instrument.get("enabled").booleanValue()
                || !"ACTIVO".equals(instrument.path("state").asText())
                || !market.path("enabled").isBoolean()
                || !market.get("enabled").booleanValue()
                || !market.path("code").isTextual()
                || !market.get("code").asText().matches("[A-Z0-9_]{1,30}")) throw unavailable();
        return new Instrumento(
                instrument.get("id").longValue(), symbol, market.get("code").asText());
    }

    private ProteccionOrdenException unavailable() {
        return new ProteccionOrdenException(
                503,
                "CATALOG_UNAVAILABLE",
                "No pudimos verificar si la acción y su mercado están habilitados. Intenta de"
                    + " nuevo");
    }
}
