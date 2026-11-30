package co.edu.udistrital.acciones.m13administracion;

import co.edu.udistrital.acciones.m13administracion.infrastructure.http.RemoteClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminOwnerTransportTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<ObservedRequest> observed = new AtomicReference<>();
    private HttpServer server;
    private String base;
    private int responseStatus;
    private String responseBody;

    @BeforeEach
    void startOwnerFixture() throws Exception {
        responseStatus = 200;
        responseBody = "{\"accepted\":true}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/resource", exchange -> {
            observed.set(new ObservedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopOwnerFixture() {
        server.stop(0);
    }

    @Test
    void queryEncodingAndAuthenticationReachTheOwnerWithoutNullParameters() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("query", "ACME & Partners");
        parameters.put("market", null);

        JsonNode result = new RemoteClient().get(base, "/resource", "fixture-token", parameters);

        assertThat(result.path("accepted").asBoolean()).isTrue();
        assertThat(observed.get().method()).isEqualTo("GET");
        assertThat(observed.get().query()).isEqualTo("query=ACME%20%26%20Partners");
        assertThat(observed.get().authorization()).isEqualTo("Bearer fixture-token");
        assertThat(observed.get().key()).isNull();
    }

    @Test
    void commandsPreserveTheirJsonAndIdempotencyKeyAcrossTheOwnerBoundary() throws Exception {
        JsonNode command = mapper.readTree("{\"rate\":0.02,\"reason\":\"Cambio aprobado\"}");

        JsonNode result = new RemoteClient().request(HttpMethod.PUT, base, "/resource", "fixture-token",
                Map.of(), command, "commission-command");

        assertThat(result.path("accepted").asBoolean()).isTrue();
        assertThat(observed.get().method()).isEqualTo("PUT");
        assertThat(observed.get().key()).isEqualTo("commission-command");
        assertThat(observed.get().contentType()).startsWith("application/json");
        assertThat(mapper.readTree(observed.get().body())).isEqualTo(command);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 422})
    void ownerRejectionsKeepTheirStatusForTheClient(int status) {
        responseStatus = status;

        assertThatThrownBy(() -> new RemoteClient().get(base, "/resource", "fixture-token", Map.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(status));
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void upstreamFailuresRemainUnavailableInsteadOfBecomingSuccessfulEmptyData(int status) {
        responseStatus = status;

        assertThatThrownBy(() -> new RemoteClient().get(base, "/resource", "fixture-token", Map.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void malformedOwnerJsonIsAnUnavailableSource() {
        responseBody = "not-json";

        assertThatThrownBy(() -> new RemoteClient().get(base, "/resource", "fixture-token", Map.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private record ObservedRequest(String method, String query, String authorization, String key,
                                   String contentType, String body) {}
}
