package co.edu.udistrital.acciones.m3catalogomercados;

import co.edu.udistrital.acciones.m3catalogomercados.infrastructure.security.CurrentAdministratorGuard;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CurrentAdministratorGuardContractTest {
    private final AtomicInteger identityCalls = new AtomicInteger();
    private HttpServer identity;
    private CurrentAdministratorGuard guard;
    private int identityStatus;
    private String identityBody;

    @BeforeEach
    void setUp() throws Exception {
        identityStatus = 200;
        identityBody = "{\"id\":99,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMIN\"]}";
        identity = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        identity.createContext("/api/v1/users/me", exchange -> {
            identityCalls.incrementAndGet();
            byte[] bytes = identityBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(identityStatus, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            } finally {
                exchange.close();
            }
        });
        identity.start();
        guard = new CurrentAdministratorGuard("http://127.0.0.1:" + identity.getAddress().getPort());
        authenticate(99L);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        identity.stop(0);
    }

    @Test
    void publicReadsAndValidationDoNotDependOnTheIdentityProvider() {
        SecurityContextHolder.clearContext();
        identityStatus = 503;

        assertThat(check("GET", "/api/v1/markets")).isTrue();
        assertThat(check("GET", "/api/v1/instruments/AAPL")).isTrue();
        assertThat(check("POST", "/api/v1/instruments/validate")).isTrue();
        assertThat(identityCalls).hasValue(0);
    }

    @Test
    void theCurrentAdminAliasCanManageTheCatalog() {
        assertThat(check("PATCH", "/api/v1/markets/NASDAQ")).isTrue();
        assertThat(identityCalls).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/markets", "/api/v1/catalog/markets/NASDAQ", "/api/v1/instruments/AAPL",
            "/api/v1/catalog/restrictions", "/api/v1/catalog/restrictions/01951c77-2e20-7000-8000-000000000001"
    })
    void everyManagementAliasRejectsAnAccountBlockedAfterTokenIssuance(String path) {
        identityBody = "{\"id\":99,\"estadoUsuario\":\"BLOQUEADO\",\"roles\":[\"ADMIN\"]}";

        assertStatus(HttpStatus.FORBIDDEN, () -> check("PATCH", path));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id\":100,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMIN\"]}",
            "{\"id\":99.5,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMIN\"]}",
            "{\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMIN\"]}",
            "{\"id\":99,\"estadoUsuario\":\"ACTIVO\",\"roles\":\"ADMIN\"}",
            "{\"id\":99,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\"]}"
    })
    void malformedOrForeignCurrentIdentityCannotAuthorizeAMutation(String response) {
        identityBody = response;

        assertStatus(HttpStatus.FORBIDDEN, () -> check("PUT", "/api/v1/instruments/AAPL"));
    }

    @Test
    void missingOrNonCanonicalAuthenticationNeverQueriesIdentity() {
        SecurityContextHolder.clearContext();
        assertStatus(HttpStatus.FORBIDDEN, () -> check("DELETE", "/api/v1/instruments/AAPL"));
        authenticate("99");
        assertStatus(HttpStatus.FORBIDDEN, () -> check("DELETE", "/api/v1/instruments/AAPL"));
        authenticate(99L);
        MockHttpServletRequest missing = new MockHttpServletRequest("PATCH", "/api/v1/markets/NASDAQ");
        assertStatus(HttpStatus.FORBIDDEN,
                () -> guard.preHandle(missing, new MockHttpServletResponse(), new Object()));
        missing.addHeader(HttpHeaders.AUTHORIZATION, "Basic fixture");
        assertStatus(HttpStatus.FORBIDDEN,
                () -> guard.preHandle(missing, new MockHttpServletResponse(), new Object()));
        assertThat(identityCalls).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void rejectedIdentityCredentialsDoNotBecomeCatalogPermission(int status) {
        identityStatus = status;

        assertStatus(HttpStatus.FORBIDDEN, () -> check("PATCH", "/api/v1/markets/NASDAQ"));
    }

    @Test
    void malformedIdentityJsonIsUnavailableRatherThanAuthorized() {
        identityBody = "not-json";

        assertStatus(HttpStatus.SERVICE_UNAVAILABLE, () -> check("PATCH", "/api/v1/markets/NASDAQ"));
    }

    private boolean check(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer fixture-token");
        return guard.preHandle(request, new MockHttpServletResponse(), new Object());
    }

    private void authenticate(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_ADMINISTRADOR"))));
    }

    private void assertStatus(HttpStatus status, org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(status));
    }
}
