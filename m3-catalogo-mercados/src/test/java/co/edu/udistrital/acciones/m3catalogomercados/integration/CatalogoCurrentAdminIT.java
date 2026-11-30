package co.edu.udistrital.acciones.m3catalogomercados.integration;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CatalogoCurrentAdminIT extends CatalogoIntegrationSupport {
    @Test void preservesProductionGetValidationContract() throws Exception {
        mvc.perform(get("/api/v1/instruments/validate").param("symbols","AAPL","NOEXISTE").param("market","NASDAQ"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.validos.length()").value(1)).andExpect(jsonPath("$.validos[0]").value("AAPL"));
    }
    @Test void oldAdministratorJwtCannotMutateCatalogWhenAccountIsBlocked() throws Exception {
        identityBody.set("{\"id\":99,\"estadoUsuario\":\"BLOQUEADO\",\"roles\":[\"ADMINISTRADOR\"]}");
        mvc.perform(patch("/api/v1/markets/NASDAQ").header("Authorization",admin()).header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT habilitado FROM mercado WHERE codigo='NASDAQ'",Boolean.class)).isTrue();
    }
    @Test void revokedRoleCannotBeRecoveredFromOldJwt() throws Exception {
        identityBody.set("{\"id\":99,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\"]}");
        mvc.perform(patch("/api/v1/instruments/AAPL").header("Authorization",admin()).header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content("{\"state\":\"SUSPENDIDO\"}"))
            .andExpect(status().isForbidden());
    }
    @Test void unavailableIdentityRejectsMutationButKeepsCatalogReadsWorking() throws Exception {
        identityStatus.set(503);
        mvc.perform(patch("/api/v1/markets/NASDAQ").header("Authorization",admin()).header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/markets")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/instruments/validate").contentType(MediaType.APPLICATION_JSON).content("{\"symbols\":[\"AAPL\"]}"))
            .andExpect(status().isOk());
    }
    @Test void serviceRegistrationCatalogReadsDoNotRequireAdministrator() throws Exception {
        String token=Jwts.builder().subject("900000001").issuer("m1-identidad").claim("roles",List.of("SISTEMA"))
            .expiration(Date.from(Instant.now().plusSeconds(60))).signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8))).compact();
        identityStatus.set(503);mvc.perform(get("/api/v1/instruments/sectors").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    }
    private String admin(){return "Bearer "+Jwts.builder().subject("99").claim("roles",List.of("ADMINISTRADOR")).expiration(Date.from(Instant.now().plusSeconds(60)))
        .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8))).compact();}
}
