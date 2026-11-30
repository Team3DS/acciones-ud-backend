package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.SecurityConfig;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

@WebMvcTest(controllers = JwtHeaderAuthenticationHttpTest.Probe.class,
        properties = "app.jwt.secret=m5-header-tests-at-least-thirty-two-bytes-long")
@Import({SecurityConfig.class, JwtTokenValidator.class, UnauthorizedEntryPoint.class,
        ForbiddenAccessHandler.class, JwtHeaderAuthenticationHttpTest.Probe.class})
class JwtHeaderAuthenticationHttpTest {
    private static final String SECRET = "m5-header-tests-at-least-thirty-two-bytes-long";
    private static final AtomicInteger REACHED = new AtomicInteger();
    @Autowired MockMvc http;

    @BeforeEach void reset() { REACHED.set(0); }

    @ParameterizedTest
    @ValueSource(strings = {"INVERSIONISTA", "ADMINISTRADOR", "DIRECTIVO", "SISTEMA"})
    void identityHeadersNeverAuthorizeReadsOrWrites(String role) throws Exception {
        http.perform(get("/api/v1/orders").header("X-User-Id", "7").header("X-User-Roles", role))
                .andExpect(status().isUnauthorized());
        http.perform(post("/api/v1/orders").header("X-User-Id", "7").header("X-User-Roles", role)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        assertThat(REACHED).hasValue(0);
    }

    @Test void invalidAndExpiredJwtCannotFallBackToForgedHeaders() throws Exception {
        for (String bearer : List.of("invalid", token("7", null, List.of("INVERSIONISTA"), -30))) {
            http.perform(get("/api/v1/orders").header("Authorization", "Bearer " + bearer)
                            .header("X-User-Id", "8").header("X-User-Roles", "ADMINISTRADOR"))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(REACHED).hasValue(0);
    }

    @Test void validUserJwtWinsOverForgedHeaderIdentityAndRoles() throws Exception {
        http.perform(get("/api/v1/orders")
                        .header("Authorization", "Bearer " + token("7", null, List.of("INVERSIONISTA"), 60))
                        .header("X-User-Id", "8").header("X-User-Roles", "ADMINISTRADOR"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(7))
                .andExpect(jsonPath("$.roles[0]").value("INVERSIONISTA"));
        assertThat(REACHED).hasValue(1);
    }

    @Test void signedAdministratorAndInternalServiceCallsStillAuthenticate() throws Exception {
        http.perform(get("/internal/admin/commissions")
                        .header("Authorization", "Bearer " + token("8", null, List.of("ADMINISTRADOR"), 60)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(8));
        http.perform(get("/internal/reporting/transactions")
                        .header("Authorization", "Bearer " + token("900000011", "m11-reportes", List.of("SISTEMA"), 60)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(900000011))
                .andExpect(jsonPath("$.roles[0]").value("SISTEMA"));
        assertThat(REACHED).hasValue(2);
    }

    private String token(String subject, String issuer, List<String> roles, int seconds) {
        return Jwts.builder().subject(subject).issuer(issuer).claim("roles", roles)
                .expiration(Date.from(Instant.now().plusSeconds(seconds)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    @RestController
    static class Probe {
        @RequestMapping({"/api/v1/orders", "/internal/admin/commissions", "/internal/reporting/transactions"})
        Map<String, Object> identity(@AuthenticationPrincipal AuthenticatedUser user) {
            REACHED.incrementAndGet();
            return Map.of("userId", user.userId(), "roles", user.roles());
        }
    }
}
