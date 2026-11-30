package co.edu.udistrital.acciones.m9perfil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.acciones.m9perfil.infrastructure.http.RemoteClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class RemoteClientContractTest {
    private final RemoteClient client = new RemoteClient();
    private final AtomicReference<CapturedRequest> captured = new AtomicReference<>();
    private HttpServer server;
    private String base;
    private int status = 200;
    private String response = "{\"ok\":true}";

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            captured.set(new CapturedRequest(exchange.getRequestMethod(), exchange.getRequestURI().toASCIIString(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() { server.stop(0); }

    @Test
    void getForwardsTheOwnersTokenAndEncodesQueryValuesWithoutNullParameters() {
        Map<String, Object> query = new HashMap<>();
        query.put("query", "Mercado & Salud");
        query.put("ignored", null);

        assertThat(client.get(base, "/api/v1/markets", "fixture-token", query).path("ok").asBoolean()).isTrue();

        var request = captured.get();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri()).contains("query=Mercado%20%26%20Salud").doesNotContain("ignored");
        assertThat(request.authorization()).isEqualTo("Bearer fixture-token");
        assertThat(request.key()).isNull();
        assertThat(request.body()).isEmpty();
    }

    @Test
    void profileMutationForwardsItsIdempotencyKeyAndJsonBody() {
        client.request(HttpMethod.PUT, base, "/api/v1/users/me", "fixture-token", Map.of(),
            Map.of("nombres", "Prueba"), "fixture-request-key");

        var request = captured.get();
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.uri()).isEqualTo("/api/v1/users/me");
        assertThat(request.key()).isEqualTo("fixture-request-key");
        assertThat(request.contentType()).startsWith("application/json");
        assertThat(request.body()).isEqualTo("{\"nombres\":\"Prueba\"}");
    }

    @Test
    void ownerValidationStatusIsPreservedWithoutExposingTheUpstreamBody() {
        status = 422;
        response = "{\"diagnostic\":\"fixture internal details\"}";

        assertThatThrownBy(() -> client.get(base, "/validation", "fixture-token", Map.of()))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode().value()).isEqualTo(422);
                assertThat(error.getReason()).isEqualTo("El servicio propietario rechazó la solicitud.");
                assertThat(error.getMessage()).doesNotContain("fixture internal details");
            });
    }

    @Test
    void providerFailureBecomesServiceUnavailableWithoutExposingDiagnostics() {
        status = 500;
        response = "{\"diagnostic\":\"fixture internal details\"}";

        assertThatThrownBy(() -> client.get(base, "/failure", "fixture-token", Map.of()))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(error.getReason()).isEqualTo("La fuente de datos no está disponible.");
                assertThat(error.getMessage()).doesNotContain("fixture internal details");
            });
    }

    @Test
    void malformedProviderJsonIsNotInterpretedAsAnEmptySuccessfulProfile() {
        response = "{invalid-json";

        assertThatThrownBy(() -> client.get(base, "/invalid", "fixture-token", Map.of()))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(error.getReason()).isEqualTo("No fue posible consultar la fuente de datos.");
            });
    }

    private record CapturedRequest(String method, String uri, String authorization, String key,
            String contentType, String body) {}
}
