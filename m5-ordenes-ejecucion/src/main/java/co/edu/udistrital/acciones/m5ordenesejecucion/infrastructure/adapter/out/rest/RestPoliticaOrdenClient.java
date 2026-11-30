package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PoliticaOrdenPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.RestClientConfig;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component
public class RestPoliticaOrdenClient implements PoliticaOrdenPort {
    private final RestTemplate http;
    private final String m1;
    private final String m9;

    public RestPoliticaOrdenClient(
            @Qualifier(RestClientConfig.REST_TEMPLATE_INTERNO) RestTemplate http,
            @Value("${app.m1-client.base-url:http://m1-identidad:8081}") String m1,
            @Value("${app.m9-client.base-url:http://m9-perfil:8089}") String m9) {
        this.http = http;
        this.m1 = m1;
        this.m9 = m9;
    }

    public void comprobarEstado(long user) {
        JsonNode body = get(m1 + "/internal/users/{id}/trading-status", user);
        if (!body.path("tradingAllowed").isBoolean()) throw unavailable();
        if (!body.path("tradingAllowed").asBoolean()) {
            throw new ProteccionOrdenException(
                    403, "TRADING_DISABLED", "Tu cuenta no está habilitada para operar");
        }
    }

    public Preferencias preferencias(long user) {
        JsonNode body = get(m9 + "/internal/profile/{id}/preferences", user);
        if (body.path("userId").asLong() != user
                || !body.has("dailyOrderLimit")
                || !body.has("secondOtpThreshold")) {
            throw unavailable();
        }
        Integer limit = null;
        BigDecimal threshold = null;
        if (!body.path("dailyOrderLimit").isNull()) {
            JsonNode value = body.path("dailyOrderLimit");
            if (!value.isIntegralNumber()
                    || !value.canConvertToInt()
                    || value.asInt() < 1
                    || value.asInt() > 10000) throw unavailable();
            limit = value.asInt();
        }
        if (!body.path("secondOtpThreshold").isNull()) {
            JsonNode value = body.path("secondOtpThreshold");
            if (!value.isNumber() || value.decimalValue().signum() <= 0) throw unavailable();
            threshold = value.decimalValue();
        }
        return new Preferencias(limit, threshold);
    }

    public Challenge challenge(long user, String digest) {
        JsonNode body = post(user, "challenge", Map.of("orderDigest", digest));
        try {
            UUID id = UUID.fromString(body.path("challengeId").asText());
            Instant expires = Instant.parse(body.path("expiresAt").asText());
            if (!expires.isAfter(Instant.now()) || expires.isAfter(Instant.now().plusSeconds(900)))
                throw unavailable();
            return new Challenge(id, expires);
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            throw unavailable();
        }
    }

    public void consume(long user, UUID challenge, String digest, String code) {
        JsonNode body =
                post(
                        user,
                        "consume",
                        Map.of("challengeId", challenge, "orderDigest", digest, "code", code));
        if (!body.path("accepted").isBoolean()) throw unavailable();
        if (!body.path("accepted").asBoolean()) {
            throw new ProteccionOrdenException(
                    422,
                    "ORDER_AUTH_INVALID",
                    "El código de autorización no es válido o ya venció");
        }
    }

    private JsonNode get(String url, long user) {
        try {
            JsonNode body = http.getForObject(url, JsonNode.class, user);
            if (body == null || !body.isObject()) throw unavailable();
            return body;
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private JsonNode post(long user, String action, Map<String, Object> request) {
        try {
            JsonNode body =
                    http.postForObject(
                            m1 + "/internal/order-authorizations/{id}/" + action,
                            request,
                            JsonNode.class,
                            user);
            if (body == null || !body.isObject()) throw unavailable();
            return body;
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 429) {
                throw new ProteccionOrdenException(
                        429, "ORDER_AUTH_LOCKED", "Espera antes de intentar otra autorización");
            }
            if (failure.getStatusCode().value() == 403) {
                throw new ProteccionOrdenException(
                        403, "TRADING_DISABLED", "Tu cuenta no está habilitada para operar");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private static ProteccionOrdenException unavailable() {
        return new ProteccionOrdenException(
                503,
                "ORDER_POLICY_UNAVAILABLE",
                "No pudimos comprobar las condiciones de seguridad de tu cuenta. Intenta de nuevo");
    }
}
