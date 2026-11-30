package co.edu.udistrital.acciones.m8notificaciones.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

class HilosCorreoIT extends IntegrationSupport {
    @Test
    void agrupaEstadosFondosYEjecucionDeLaMismaOrden() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(10);
        events.procesar(event("m2.fondos.reservados", Map.of("userId", 1, "orderId", "42")));
        events.procesar(event("m5.orden.ejecutada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(10);
        List<JsonNode> emails = payloads();
        assertThat(emails).hasSize(3);
        assertThat(emails)
                .allSatisfy(
                        body ->
                                assertThat(body.path("html").asText())
                                        .contains(
                                                "<!doctype html>",
                                                "background:#171717",
                                                "border-top:4px solid #b28b29",
                                                "Actividad de tu cuenta"));
        assertThat(emails.stream().filter(body -> !body.has("headers"))).hasSize(1);
        assertThat(emails.stream().filter(body -> body.has("headers")))
                .allSatisfy(
                        body -> {
                            assertThat(body.path("subject").asText())
                                    .isEqualTo("Re: Acciones UD - Actualización de tu orden");
                            assertThat(body.path("headers").path("In-Reply-To").asText())
                                    .isEqualTo("<root-fixture@example.test>");
                            assertThat(body.path("headers").path("References").asText())
                                    .isEqualTo("<root-fixture@example.test>");
                        });
        HTTP.verify(1, getRequestedFor(urlEqualTo("/emails/provider-fixture")));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM entrega_correo WHERE estado='ENVIADO'",
                                Integer.class))
                .isEqualTo(3);
    }

    @Test
    void mantieneUsuariosYOrdenesEnHilosSeparados() throws Exception {
        for (var payload :
                List.<Map<String, Object>>of(
                        Map.of("userId", 1, "orderId", 42),
                        Map.of("userId", 2, "orderId", 42),
                        Map.of("userId", 1, "orderId", 43))) {
            events.procesar(event("m5.orden.creada", payload));
        }
        deliveries.procesar(10);
        assertThat(payloads())
                .hasSize(3)
                .allSatisfy(body -> assertThat(body.has("headers")).isFalse());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM hilo_correo_orden", Integer.class))
                .isEqualTo(3);
        HTTP.verify(0, getRequestedFor(urlEqualTo("/emails/provider-fixture")));
    }

    @Test
    void reintentaConsultaDeMessageIdSinReenviarRaiz() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        HTTP.stubFor(
                get(urlEqualTo("/emails/provider-fixture"))
                        .willReturn(aResponse().withStatus(503)));
        events.procesar(event("m5.orden.ejecutada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        HTTP.verify(1, postRequestedFor(urlEqualTo("/emails")));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM entrega_correo WHERE estado='PENDIENTE'",
                                Integer.class))
                .isEqualTo(1);
        HTTP.stubFor(
                get(urlEqualTo("/emails/provider-fixture"))
                        .willReturn(okJson("{\"message_id\":\"<root-fixture@example.test>\"}")));
        adelantar();
        deliveries.procesar(10);
        HTTP.verify(2, postRequestedFor(urlEqualTo("/emails")));
        assertThat(payloads().stream().filter(body -> body.has("headers"))).hasSize(1);
    }

    @Test
    void conservaCuerpoYClaveIdempotenteTrasFalloDelEnvio() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        HTTP.stubFor(post(urlEqualTo("/emails")).willReturn(aResponse().withStatus(503)));
        events.procesar(event("m5.orden.ejecutada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        HTTP.stubFor(post(urlEqualTo("/emails")).willReturn(okJson("{\"id\":\"child-fixture\"}")));
        adelantar();
        deliveries.procesar(10);
        List<LoggedRequest> requests = HTTP.findAll(postRequestedFor(urlEqualTo("/emails")));
        List<LoggedRequest> replies =
                requests.stream()
                        .filter(request -> request.getBodyAsString().contains("In-Reply-To"))
                        .toList();
        assertThat(replies).hasSize(2);
        assertThat(replies.get(0).getBodyAsString()).isEqualTo(replies.get(1).getBodyAsString());
        assertThat(replies.get(0).getHeader("Idempotency-Key"))
                .isEqualTo(replies.get(1).getHeader("Idempotency-Key"));
        HTTP.verify(1, getRequestedFor(urlEqualTo("/emails/provider-fixture")));
    }

    @Test
    void procesaRespuestasConcurrentesConUnaSolaRaiz() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        events.procesar(event("m2.fondos.confirmados", Map.of("userId", 1, "orderId", 42)));
        events.procesar(event("m5.orden.ejecutada", Map.of("userId", 1, "orderId", 42)));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> deliveries.procesar(1));
            var second = executor.submit(() -> deliveries.procesar(1));
            assertThat(first.get() + second.get()).isEqualTo(2);
        }
        assertThat(payloads()).hasSize(3);
        assertThat(payloads().stream().filter(body -> body.has("headers"))).hasSize(2);
        HTTP.verify(1, getRequestedFor(urlEqualTo("/emails/provider-fixture")));
    }

    @Test
    void noPierdeAvisoFinancieroSiClaveNoPermiteConsultarCorreo() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        HTTP.stubFor(
                get(urlEqualTo("/emails/provider-fixture"))
                        .willReturn(aResponse().withStatus(403)));
        events.procesar(event("m5.orden.ejecutada", Map.of("userId", 1, "orderId", 42)));
        deliveries.procesar(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM entrega_correo WHERE estado='ENVIADO'",
                                Integer.class))
                .isEqualTo(2);
        assertThat(payloads())
                .anySatisfy(
                        body ->
                                assertThat(body.path("subject").asText())
                                        .isEqualTo("Re: Acciones UD - Actualización de tu orden"));
    }

    private void adelantar() {
        jdbc.update(
                "UPDATE entrega_correo SET proximo_intento_en=CURRENT_TIMESTAMP WHERE"
                        + " estado='PENDIENTE'");
    }

    private List<JsonNode> payloads() throws Exception {
        var result = new java.util.ArrayList<JsonNode>();
        for (LoggedRequest request : HTTP.findAll(postRequestedFor(urlEqualTo("/emails")))) {
            result.add(mapper.readTree(request.getBody()));
        }
        return result;
    }
}
