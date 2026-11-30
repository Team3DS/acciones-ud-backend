package co.edu.udistrital.acciones.m13administracion.infrastructure.rest;

import co.edu.udistrital.acciones.m13administracion.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m13administracion.infrastructure.persistence.AdminAuditStore;
import co.edu.udistrital.acciones.m13administracion.infrastructure.security.Caller;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','ADMIN') and !hasRole('SISTEMA')")
public class AdminController {
    private final RemoteClient remote;
    private final AdminAuditStore audit;
    private final ObjectMapper mapper;
    private final String identity;
    private final String catalog;
    private final String orders;

    public AdminController(RemoteClient remote, AdminAuditStore audit, ObjectMapper mapper,
            @Value("${app.m1-base-url}") String identity, @Value("${app.m3-base-url}") String catalog,
            @Value("${app.m5-base-url}") String orders) {
        this.remote = remote; this.audit = audit; this.mapper = mapper; this.identity = identity; this.catalog = catalog; this.orders = orders;
    }

    @ModelAttribute
    public void currentAdministrator(@AuthenticationPrincipal Caller caller) {
        caller.requireUser();
        if (!caller.roles().contains("ADMINISTRADOR") && !caller.roles().contains("ADMIN")) denied();
        JsonNode current=remote.get(identity,"/api/v1/users/me",caller.token(),Map.of());
        if(current==null || !current.path("id").isIntegralNumber() || !current.get("id").canConvertToLong()
                || current.get("id").longValue()!=caller.userId() || !"ACTIVO".equals(current.path("estadoUsuario").asText())
                || !current.path("roles").isArray()) denied();
        boolean administrator=false;
        for(JsonNode role:current.get("roles")) if("ADMINISTRADOR".equals(role.asText()) || "ADMIN".equals(role.asText()))administrator=true;
        if(!administrator)denied();
    }

    @GetMapping("/users")
    public JsonNode users(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String query, @AuthenticationPrincipal Caller caller) {
        return remote.get(identity, "/internal/admin/users", caller.token(), Map.of("page", page, "size", size, "query", query));
    }

    @PatchMapping("/users/{userId}/status")
    public JsonNode status(@PathVariable long userId, @RequestBody JsonNode command,
            @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Caller caller) {
        if (userId < 1) throw new IllegalArgumentException("Usuario inválido.");
        return perform(caller, key, "users/"+userId+"/status", command, HttpMethod.PATCH, identity,
                "/internal/admin/users/"+userId+"/status", Map.of());
    }

    @GetMapping("/markets")
    public JsonNode markets(@AuthenticationPrincipal Caller caller) {
        var rows = mapper.createArrayNode();
        remote.get(catalog, "/api/v1/markets", caller.token(), Map.of("enabled", true)).forEach(rows::add);
        remote.get(catalog, "/api/v1/markets", caller.token(), Map.of("enabled", false)).forEach(rows::add);
        return rows;
    }

    @PatchMapping("/markets/{code}")
    public JsonNode market(@PathVariable String code, @RequestBody JsonNode command,
            @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Caller caller) {
        validCode(code);
        return perform(caller, key, "markets/"+code, command, HttpMethod.PATCH, catalog, "/api/v1/markets/"+code, Map.of());
    }

    @GetMapping("/instruments")
    public JsonNode instruments(@RequestParam Map<String,String> params, @AuthenticationPrincipal Caller caller) {
        Set<String> allowed = Set.of("query", "market", "sector", "enabled", "page", "size", "sort", "direction");
        if (!allowed.containsAll(params.keySet())) throw new IllegalArgumentException("Filtro de catálogo desconocido.");
        return remote.get(catalog, "/api/v1/instruments", caller.token(), params);
    }

    @PatchMapping("/instruments/{symbol}")
    public JsonNode instrument(@PathVariable String symbol, @RequestParam(required=false) String market,
            @RequestBody JsonNode command, @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Caller caller) {
        if (!symbol.matches("[A-Z0-9][A-Z0-9.-]{0,19}")) throw new IllegalArgumentException("Símbolo inválido.");
        if (market != null) validCode(market);
        return perform(caller, key, "instruments/"+symbol+":"+market, command, HttpMethod.PATCH, catalog,
                "/api/v1/instruments/"+symbol, market == null ? Map.of() : Map.of("market", market));
    }

    @GetMapping("/commissions")
    public JsonNode commissions(@AuthenticationPrincipal Caller caller) {
        return remote.get(orders, "/internal/admin/commissions", caller.token(), Map.of());
    }

    @PutMapping("/commissions/{market}")
    public JsonNode commission(@PathVariable String market, @RequestBody JsonNode command,
            @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Caller caller) {
        validCode(market);
        return perform(caller, key, "commissions/"+market, command, HttpMethod.PUT, orders, "/internal/admin/commissions/"+market, Map.of());
    }

    @GetMapping("/restrictions")
    public JsonNode restrictions(@AuthenticationPrincipal Caller caller) { return remote.get(catalog, "/api/v1/catalog/restrictions", caller.token(), Map.of()); }

    @PostMapping("/restrictions")
    public JsonNode restriction(@RequestBody JsonNode command, @RequestHeader("Idempotency-Key") String key,
            @AuthenticationPrincipal Caller caller) {
        return perform(caller, key, "restrictions", command, HttpMethod.POST, catalog, "/api/v1/catalog/restrictions", Map.of());
    }

    @DeleteMapping("/restrictions/{id}")
    public JsonNode cancel(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Caller caller) {
        return perform(caller, key, "restrictions/"+id, mapper.createObjectNode(), HttpMethod.DELETE, catalog, "/api/v1/catalog/restrictions/"+id, Map.of());
    }

    @GetMapping("/audit")
    public List<Map<String,Object>> audit(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return audit.list(page, size); }

    private JsonNode perform(Caller caller, String key, String resource, JsonNode command, HttpMethod method,
            String base, String path, Map<String,?> params) {
        if (!command.isObject() || command.size() > 20 || command.toString().length() > 10000) throw new IllegalArgumentException("Comando inválido.");
        Set<String> allowed=resource.startsWith("users/")?Set.of("estado","motivo"):
            resource.startsWith("markets/")?Set.of("name","enabled","country","tradingHours"):
            resource.startsWith("instruments/")?Set.of("name","lotSize","tickSize","state"):
            resource.startsWith("commissions/")?Set.of("rate","reason"):
            resource.equals("restrictions")?Set.of("targetType","targetCode","market","startsAt","endsAt","reason"):Set.of();
        command.fieldNames().forEachRemaining(field->{if(!allowed.contains(field))throw new IllegalArgumentException("El comando contiene campos desconocidos.");});
        if(command.hasNonNull("tradingHours"))command.get("tradingHours").fieldNames().forEachRemaining(field->{if(!Set.of("open","close").contains(field))throw new IllegalArgumentException("Horario desconocido.");});
        return audit.perform(caller.userId(), key, resource, command,
                () -> remote.request(method, base, path, caller.token(), params, command, key));
    }

    private void validCode(String code) { if (!code.matches("[A-Z0-9_]{1,30}")) throw new IllegalArgumentException("Código inválido."); }
    private void denied(){throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"La cuenta no tiene administración activa.");}
}
