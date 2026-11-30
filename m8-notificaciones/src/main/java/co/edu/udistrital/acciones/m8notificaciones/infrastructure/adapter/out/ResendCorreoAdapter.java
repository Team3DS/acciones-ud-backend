package co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.out;

import co.edu.udistrital.acciones.m8notificaciones.application.port.out.CorreoException;
import co.edu.udistrital.acciones.m8notificaciones.application.port.out.CorreoPort;
import co.edu.udistrital.acciones.m8notificaciones.domain.Correo;
import co.edu.udistrital.acciones.m8notificaciones.domain.DireccionCorreo;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class ResendCorreoAdapter implements CorreoPort {
    private final RestClient http;
    private final String from;
    private final String apiKey;
    private final String readApiKey;

    public ResendCorreoAdapter(
            String base, String apiKey, String from) {
        this(base,apiKey,from,apiKey);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ResendCorreoAdapter(
            @Value("${app.resend.base-url}") String base,
            @Value("${app.resend.api-key:}") String apiKey,
            @Value("${app.resend.from}") String from,
            @Value("${app.resend.read-api-key:${app.resend.api-key:}}") String readApiKey) {
        this.from = from;
        this.apiKey = apiKey;
        this.readApiKey = readApiKey==null || readApiKey.isBlank() ? apiKey : readApiKey;
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(3))
                                .build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().baseUrl(base).requestFactory(factory).build();
    }

    @Override
    public String enviar(UUID id, Correo mail) {
        if (apiKey.isBlank() || from.isBlank()) {
            throw new CorreoException("RESEND_NO_CONFIGURADO", true);
        }
        if (!DireccionCorreo.valida(mail.to())) {
            throw new CorreoException("DESTINATARIO_INVALIDO", false);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", from);
        payload.put("to", List.of(mail.to()));
        payload.put("subject", mail.subject());
        payload.put("html", mail.html());
        if (mail.inReplyTo() != null) {
            if (!messageIdValido(mail.inReplyTo())) {
                throw new CorreoException("HILO_MESSAGE_ID_INVALIDO", false);
            }
            payload.put(
                    "headers",
                    Map.of("In-Reply-To", mail.inReplyTo(), "References", mail.inReplyTo()));
        }
        try {
            JsonNode response =
                    http.post()
                            .uri("/emails")
                            .header("Authorization", "Bearer " + apiKey)
                            .header("Idempotency-Key", "m8/" + id)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .body(payload)
                            .retrieve()
                            .body(JsonNode.class);
            if (response == null
                    || !response.path("id").isTextual()
                    || response.path("id").asText().isBlank()
                    || response.path("id").asText().length() > 100) {
                throw new CorreoException("RESPUESTA_RESEND_INVALIDA", true);
            }
            return response.path("id").asText();
        } catch (RestClientResponseException exception) {
            int code = exception.getStatusCode().value();
            throw new CorreoException("RESEND_HTTP_" + code, code == 429 || code >= 500);
        } catch (ResourceAccessException exception) {
            throw new CorreoException("RESEND_NO_DISPONIBLE", true);
        } catch (org.springframework.web.client.RestClientException exception) {
            throw new CorreoException("RESPUESTA_RESEND_INVALIDA", true);
        }
    }

    @Override
    public String messageId(String providerId) {
        if (readApiKey.isBlank()) {
            throw new CorreoException("RESEND_NO_CONFIGURADO", true);
        }
        if (providerId == null || !providerId.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new CorreoException("HILO_PROVEEDOR_INVALIDO", false);
        }
        try {
            JsonNode response =
                    http.get()
                            .uri("/emails/{id}", providerId)
                    .header("Authorization", "Bearer " + readApiKey)
                            .retrieve()
                            .body(JsonNode.class);
            String messageId = response == null ? null : response.path("message_id").textValue();
            if (messageId == null || messageId.isBlank()) {
                throw new CorreoException("HILO_MESSAGE_ID_PENDIENTE", true);
            }
            if (!messageIdValido(messageId)) {
                throw new CorreoException("HILO_MESSAGE_ID_INVALIDO", false);
            }
            return messageId;
        } catch (RestClientResponseException exception) {
            int code = exception.getStatusCode().value();
            throw new CorreoException("RESEND_HTTP_" + code, code == 429 || code >= 500);
        } catch (ResourceAccessException exception) {
            throw new CorreoException("RESEND_NO_DISPONIBLE", true);
        } catch (org.springframework.web.client.RestClientException exception) {
            throw new CorreoException("RESPUESTA_RESEND_INVALIDA", true);
        }
    }

    private static boolean messageIdValido(String messageId) {
        return messageId.length() <= 998 && messageId.matches("<[^<>\\s@]+@[^<>\\s@]+>");
    }
}
