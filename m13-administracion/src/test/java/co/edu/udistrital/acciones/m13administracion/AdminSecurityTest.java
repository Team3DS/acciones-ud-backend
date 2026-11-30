package co.edu.udistrital.acciones.m13administracion;

import co.edu.udistrital.acciones.m13administracion.infrastructure.config.*;
import co.edu.udistrital.acciones.m13administracion.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m13administracion.infrastructure.persistence.AdminAuditStore;
import co.edu.udistrital.acciones.m13administracion.infrastructure.rest.AdminController;
import co.edu.udistrital.acciones.m13administracion.infrastructure.security.JwtTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=AdminController.class,properties="app.jwt-secret=admin-security-tests-at-least-thirty-two-bytes")
@Import({SecurityConfiguration.class,JwtTokens.class,ApiErrors.class})
class AdminSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean RemoteClient remote;
    @MockBean AdminAuditStore audit;
    @Test void onlyAdministratorCanReadUsers() throws Exception {
        mvc.perform(get("/api/v1/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/users").header("Authorization","Bearer "+token(List.of("INVERSIONISTA")))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/users").header("Authorization","Bearer "+token(List.of("DIRECTIVO")))).andExpect(status().isForbidden());
        verifyNoInteractions(remote);
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\",\"ADMINISTRADOR\"]}"));
        when(remote.get(anyString(),eq("/internal/admin/users"),anyString(),anyMap())).thenReturn(new ObjectMapper().createObjectNode());
        mvc.perform(get("/api/v1/admin/users").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR")))).andExpect(status().isOk());
    }
    @Test void systemCannotPromoteItselfIntoAdminApi() throws Exception {
        mvc.perform(get("/api/v1/admin/users").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR","SISTEMA"))))
            .andExpect(status().isForbidden());verifyNoInteractions(remote);
    }
    @Test void oldAdministratorTokenCannotBypassBlockedAccountOrRevokedRole() throws Exception {
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"BLOQUEADO\",\"roles\":[\"ADMINISTRADOR\"]}"));
        mvc.perform(get("/api/v1/admin/commissions").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR")))).andExpect(status().isForbidden());
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\"]}"));
        mvc.perform(get("/api/v1/admin/commissions").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR")))).andExpect(status().isForbidden());
        verify(remote,never()).get(anyString(),eq("/internal/admin/commissions"),anyString(),anyMap());
    }
    @Test void unrelatedPrivateFieldsCannotBeStoredInAuditCommand() throws Exception {
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"ADMINISTRADOR\"]}"));
        mvc.perform(put("/api/v1/admin/commissions/NYSE").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR")))
                .header("Idempotency-Key","command").contentType("application/json").content("{\"rate\":0.02,\"reason\":\"Ajuste\",\"password\":\"dummy-private-field\"}"))
            .andExpect(status().isBadRequest());verifyNoInteractions(audit);
    }
    @Test void ambientCookiesSessionAndBasicCredentialsCannotAuthenticate() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new org.springframework.security.core.context.SecurityContextImpl(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                "7", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMINISTRADOR")))));
        mvc.perform(get("/api/v1/admin/commissions").session(session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/commissions").cookie(new jakarta.servlet.http.Cookie("access_token", "ambient-token"),
                new jakarta.servlet.http.Cookie("JSESSIONID", "ambient-session"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/commissions").header("Authorization", "Basic dXNlcjpwYXNz"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(audit,remote);
    }

    private String token(List<String> roles) {
        return Jwts.builder().subject("7").claim("roles",roles).expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(Keys.hmacShaKeyFor("admin-security-tests-at-least-thirty-two-bytes".getBytes(StandardCharsets.UTF_8))).compact();
    }
}
