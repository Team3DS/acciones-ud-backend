package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.DatosMercadoNoDisponiblesException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.RestClientConfig;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;

@Component
public class RestDatosMercadoClient implements DatosMercadoClientPort {

    private static final Logger log = LoggerFactory.getLogger(RestDatosMercadoClient.class);

    private final RestTemplate restTemplate;
    private final String baseUrl;

    // M4 exige token: el cliente interno agrega el de sistema.
    public RestDatosMercadoClient(
            @Qualifier(RestClientConfig.REST_TEMPLATE_INTERNO) RestTemplate restTemplate,
            @Value("${app.m4-client.base-url:http://m4-datos-mercado:8084}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean esMercadoAbierto(String market) {
        String url = baseUrl + "/api/v1/market/status?market=" + market;
        Map<String, Object> response = consultar(url);
        Object estado = response == null ? null : response.get("estado");
        if (estado instanceof String texto) {
            if ("ABIERTO".equalsIgnoreCase(texto)) {
                return true;
            }
            if ("CERRADO".equalsIgnoreCase(texto)
                    || "PRE_MARKET".equalsIgnoreCase(texto)
                    || "AFTER_HOURS".equalsIgnoreCase(texto)) {
                return false;
            }
        }
        throw new DatosMercadoNoDisponiblesException();
    }

    @Override
    @SuppressWarnings("unchecked")
    public BigDecimal obtenerPrecioEstimado(String symbol) {
        String url = baseUrl + "/api/v1/quotes/" + symbol;
        Map<String, Object> response = consultar(url);
        Object value = response == null ? null : response.get("price");
        if (value instanceof Number || value instanceof String) {
            try {
                BigDecimal price = new BigDecimal(value.toString());
                if (price.signum() > 0) {
                    return price;
                }
            } catch (NumberFormatException ex) {
                throw new DatosMercadoNoDisponiblesException(ex);
            }
        }
        throw new DatosMercadoNoDisponiblesException();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> consultar(String url) {
        try {
            return restTemplate.getForObject(url, Map.class);
        } catch (RestClientException ex) {
            log.warn(
                    "M4 no pudo proporcionar los datos de mercado ({})",
                    ex.getClass().getSimpleName());
            throw new DatosMercadoNoDisponiblesException(ex);
        }
    }

    @Override public java.time.Instant cierreSesion(String market,java.time.Instant at){
        var response=consultar(baseUrl+"/api/v1/market/session?market="+market+"&at="+at);
        try{
            if(response==null || !market.equals(response.get("market")))throw new DatosMercadoNoDisponiblesException();
            java.time.Instant open=java.time.Instant.parse(String.valueOf(response.get("openAt")));
            java.time.Instant close=java.time.Instant.parse(String.valueOf(response.get("closeAt")));
            if(!open.isBefore(close) || !close.isAfter(at))throw new DatosMercadoNoDisponiblesException();
            return close;
        }catch(java.time.DateTimeException ex){throw new DatosMercadoNoDisponiblesException(ex);}
    }
}
