package co.edu.udistrital.acciones.m9perfil;

import co.edu.udistrital.acciones.m9perfil.application.ProfileService;
import co.edu.udistrital.acciones.m9perfil.domain.ProfilePreferences;
import co.edu.udistrital.acciones.m9perfil.infrastructure.config.*;
import co.edu.udistrital.acciones.m9perfil.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m9perfil.infrastructure.rest.ProfileController;
import co.edu.udistrital.acciones.m9perfil.infrastructure.security.JwtTokens;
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

@WebMvcTest(controllers=ProfileController.class,properties="app.jwt-secret=profile-security-tests-at-least-thirty-two-bytes")
@Import({SecurityConfiguration.class,JwtTokens.class,ApiErrors.class})
class ProfileSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean ProfileService profiles;
    @MockBean RemoteClient remote;

    @Test void missingAndExpiredTokensAreRejected() throws Exception {
        mvc.perform(get("/api/v1/profile/preferences")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/profile/preferences").header("Authorization","Bearer "+token(17,null,List.of("INVERSIONISTA"),-1))).andExpect(status().isUnauthorized());
        verifyNoInteractions(profiles);
    }

    @Test void ownerAlwaysComesFromSignedToken() throws Exception {
        when(profiles.get(17)).thenReturn(ProfilePreferences.initial(17));
        mvc.perform(get("/api/v1/profile/preferences").header("X-User-Id","18").header("Authorization","Bearer "+token(17,null,List.of("INVERSIONISTA"),60)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(17));
        verify(profiles).get(17);verify(profiles,never()).get(18);
    }

    @Test void internalPreferencesRequireSpecificServiceIdentityAndIssuer() throws Exception {
        String path="/internal/profile/17/preferences";
        mvc.perform(get(path).header("Authorization","Bearer "+token(17,null,List.of("INVERSIONISTA"),60))).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization","Bearer "+token(900000005,"wrong",List.of("SISTEMA"),60))).andExpect(status().isForbidden());
        when(profiles.get(17)).thenReturn(ProfilePreferences.initial(17));
        mvc.perform(get(path).header("Authorization","Bearer "+token(900000005,"m5-ordenes-ejecucion",List.of("SISTEMA"),60))).andExpect(status().isOk());
    }

    @Test void serviceTokenCannotEditOrReadInteractiveProfile() throws Exception {
        mvc.perform(get("/api/v1/profile/preferences").header("Authorization","Bearer "+token(900000005,"m5-ordenes-ejecucion",List.of("SISTEMA"),60)))
            .andExpect(status().isForbidden());
    }

    @Test void ambientCookiesSessionAndBasicCredentialsCannotAuthenticate() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new org.springframework.security.core.context.SecurityContextImpl(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                "7", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMINISTRADOR")))));
        mvc.perform(get("/api/v1/profile/preferences").session(session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/profile/preferences").cookie(new jakarta.servlet.http.Cookie("access_token", "ambient-token"),
                new jakarta.servlet.http.Cookie("JSESSIONID", "ambient-session"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/profile/preferences").header("Authorization", "Basic dXNlcjpwYXNz"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(profiles,remote);
    }

    private String token(long id,String issuer,List<String> roles,int seconds) {
        return Jwts.builder().subject(Long.toString(id)).issuer(issuer).claim("roles",roles).expiration(Date.from(Instant.now().plusSeconds(seconds)))
            .signWith(Keys.hmacShaKeyFor("profile-security-tests-at-least-thirty-two-bytes".getBytes(StandardCharsets.UTF_8))).compact();
    }
}
