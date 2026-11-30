package co.edu.udistrital.acciones.m8notificaciones.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

class RegistroCorreoIT extends IntegrationSupport {
    @Test
    void registroEnviaUnaSolaBienvenidaConOtpYNoPublicaElCodigoEnLaApp() throws Exception {
        var registration =
                event(
                        "m1.registro.verificacion.solicitada",
                        Map.of(
                                "userId", 7,
                                "email", "fixture@example.test",
                                "code", "123456",
                                "expiresAt", Instant.now().plusSeconds(300).toString()));
        events.procesar(registration);
        events.procesar(registration);
        deliveries.procesar(10);
        var requests = HTTP.findAll(postRequestedFor(urlEqualTo("/emails")));
        assertThat(requests).hasSize(1);
        var body = mapper.readTree(requests.getFirst().getBody());
        assertThat(body.path("subject").asText()).isEqualTo("Bienvenido a Acciones UD");
        assertThat(org.springframework.web.util.HtmlUtils.htmlUnescape(body.path("html").asText()))
                .contains(
                        "Tu cuenta se ha creado exitosamente",
                        "123456",
                        "sin volver a iniciar sesión",
                        "hora de Bogotá",
                        "<!doctype html>");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notificacion", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM hilo_correo_orden", Integer.class))
                .isZero();
    }
}
