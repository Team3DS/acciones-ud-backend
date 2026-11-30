package co.edu.udistrital.acciones.m13administracion;

import co.edu.udistrital.acciones.m13administracion.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m13administracion.infrastructure.persistence.AdminAuditStore;
import co.edu.udistrital.acciones.m13administracion.infrastructure.rest.AdminController;
import co.edu.udistrital.acciones.m13administracion.infrastructure.security.Caller;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminContractBehaviorTest {
    private static final String IDENTITY = "http://identity.invalid";
    private static final String CATALOG = "http://catalog.invalid";
    private static final String ORDERS = "http://orders.invalid";
    private final ObjectMapper mapper = new ObjectMapper();
    private final Caller caller = new Caller(42L, Set.of("ADMINISTRADOR"), "m1-identidad", "fixture-token");
    private RemoteClient remote;
    private AdminAuditStore audit;
    private AdminController controller;

    @BeforeEach
    void setUp() {
        remote = mock(RemoteClient.class);
        audit = mock(AdminAuditStore.class);
        controller = new AdminController(remote, audit, mapper, IDENTITY, CATALOG, ORDERS);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id\":42,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\"]}",
            "{\"id\":42,\"estadoUsuario\":\"BLOQUEADO\",\"roles\":[\"ADMINISTRADOR\"]}",
            "{\"id\":43,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMINISTRADOR\"]}",
            "{\"id\":42.5,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMINISTRADOR\"]}",
            "{\"id\":42,\"estadoUsuario\":\"ACTIVO\",\"roles\":\"ADMINISTRADOR\"}"
    })
    void anExistingTokenCannotBypassCurrentIdentityAndRole(String currentIdentity) throws Exception {
        when(remote.get(IDENTITY, "/api/v1/users/me", caller.token(), Map.of()))
                .thenReturn(mapper.readTree(currentIdentity));

        assertThatThrownBy(() -> controller.currentAdministrator(caller))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(audit);
    }

    @Test
    void currentAdminAliasIsAcceptedAndUserFiltersAreDelegated() throws Exception {
        when(remote.get(IDENTITY, "/api/v1/users/me", caller.token(), Map.of()))
                .thenReturn(mapper.readTree("{\"id\":42,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMIN\"]}"));
        JsonNode users = mapper.readTree("{\"content\":[],\"totalElements\":0}");
        when(remote.get(IDENTITY, "/internal/admin/users", caller.token(),
                Map.of("page", 2, "size", 10, "query", "Ana"))).thenReturn(users);

        assertThatCode(() -> controller.currentAdministrator(caller)).doesNotThrowAnyException();
        assertThat(controller.users(2, 10, "Ana", caller)).isSameAs(users);
        verifyNoInteractions(audit);
    }

    @Test
    void aNonAdministratorDoesNotQueryTheIdentityProvider() {
        Caller investor = new Caller(42L, Set.of("INVERSIONISTA"), "m1-identidad", "fixture-token");

        assertThatThrownBy(() -> controller.currentAdministrator(investor))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(remote, audit);
    }

    @Test
    void marketListingIncludesDisabledMarketsForManagement() throws Exception {
        when(remote.get(CATALOG, "/api/v1/markets", caller.token(), Map.of("enabled", true)))
                .thenReturn(mapper.readTree("[{\"code\":\"NYSE\"}]"));
        when(remote.get(CATALOG, "/api/v1/markets", caller.token(), Map.of("enabled", false)))
                .thenReturn(mapper.readTree("[{\"code\":\"NASDAQ\"}]"));

        JsonNode result = controller.markets(caller);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).path("code").asText()).isEqualTo("NYSE");
        assertThat(result.get(1).path("code").asText()).isEqualTo("NASDAQ");
    }

    @Test
    void catalogFiltersAreAllowlistedBeforeCallingTheOwner() {
        Map<String, String> filters = Map.of("query", "ACME", "market", "NASDAQ", "page", "1");
        JsonNode instruments = mapper.createArrayNode();
        when(remote.get(CATALOG, "/api/v1/instruments", caller.token(), filters)).thenReturn(instruments);

        assertThat(controller.instruments(filters, caller)).isSameAs(instruments);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.instruments(Map.of("userId", "999"), caller));
        verifyNoInteractions(audit);
    }

    @Test
    void instrumentCommandsKeepTheirMarketScopeAndAuditIdentity() throws Exception {
        JsonNode command = mapper.readTree("{\"name\":\"ACME\",\"state\":\"ACTIVO\"}");
        JsonNode accepted = mapper.readTree("{\"updated\":true}");
        executeAuditedCommand();
        when(remote.request(HttpMethod.PATCH, CATALOG, "/api/v1/instruments/ACME", caller.token(),
                Map.of("market", "NASDAQ"), command, "edit-instrument")).thenReturn(accepted);

        assertThat(controller.instrument("ACME", "NASDAQ", command, "edit-instrument", caller))
                .isSameAs(accepted);
        verify(audit).perform(eq(42L), eq("edit-instrument"), eq("instruments/ACME:NASDAQ"),
                eq(command), any());
    }

    @Test
    void commissionChangesPreserveFractionalRateAndReason() throws Exception {
        JsonNode command = mapper.readTree("{\"rate\":0.02,\"reason\":\"Tarifa revisada\"}");
        executeAuditedCommand();
        when(remote.request(HttpMethod.PUT, ORDERS, "/internal/admin/commissions/NYSE", caller.token(),
                Map.of(), command, "commission-key")).thenReturn(command);

        assertThat(controller.commission("NYSE", command, "commission-key", caller)).isSameAs(command);
        verify(audit).perform(eq(42L), eq("commission-key"), eq("commissions/NYSE"), eq(command), any());
    }

    @Test
    void restrictionCancellationUsesTheUuidAndAnEmptyCommand() throws Exception {
        UUID restriction = UUID.fromString("01951c77-2e20-7000-8000-000000000024");
        JsonNode empty = mapper.createObjectNode();
        JsonNode accepted = mapper.readTree("{\"cancelled\":true}");
        executeAuditedCommand();
        when(remote.request(HttpMethod.DELETE, CATALOG, "/api/v1/catalog/restrictions/" + restriction,
                caller.token(), Map.of(), empty, "cancel-key")).thenReturn(accepted);

        assertThat(controller.cancel(restriction, "cancel-key", caller)).isSameAs(accepted);
        verify(audit).perform(eq(42L), eq("cancel-key"), eq("restrictions/" + restriction), eq(empty), any());
    }

    @Test
    void commandsWithUnknownOrOversizedFieldsNeverReachAuditOrOwner() throws Exception {
        JsonNode unknown = mapper.readTree("{\"role\":\"ADMINISTRADOR\"}");
        JsonNode unknownHours = mapper.readTree("{\"tradingHours\":{\"timezone\":\"UTC\"}}");
        JsonNode oversized = mapper.createObjectNode().put("name", "x".repeat(10001));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.status(10L, unknown, "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.market("NYSE", unknownHours, "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.market("NYSE", oversized, "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.market("NYSE", mapper.createArrayNode(), "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.instrument("ACME/../", null, unknown, "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.commission("NYSE?", unknown, "key", caller));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> controller.status(0L, mapper.createObjectNode(), "key", caller));
        verifyNoInteractions(remote, audit);
    }

    @Test
    void readOnlyManagementViewsUseTheirOwnerAndAuditStore() {
        JsonNode commissions = mapper.createArrayNode();
        JsonNode restrictions = mapper.createArrayNode();
        List<Map<String, Object>> actions = List.of(Map.of("resource", "commissions/NYSE"));
        when(remote.get(ORDERS, "/internal/admin/commissions", caller.token(), Map.of()))
                .thenReturn(commissions);
        when(remote.get(CATALOG, "/api/v1/catalog/restrictions", caller.token(), Map.of()))
                .thenReturn(restrictions);
        when(audit.list(1, 10)).thenReturn(actions);

        assertThat(controller.commissions(caller)).isSameAs(commissions);
        assertThat(controller.restrictions(caller)).isSameAs(restrictions);
        assertThat(controller.audit(1, 10)).isSameAs(actions);
    }

    private void executeAuditedCommand() {
        when(audit.perform(anyLong(), anyString(), anyString(), any(JsonNode.class), any()))
                .thenAnswer(invocation -> invocation.<Supplier<JsonNode>>getArgument(4).get());
    }
}
