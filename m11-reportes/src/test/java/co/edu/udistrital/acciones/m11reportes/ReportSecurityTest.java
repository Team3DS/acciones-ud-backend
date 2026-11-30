package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.infrastructure.config.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.export.ReportExporter;
import co.edu.udistrital.acciones.m11reportes.infrastructure.rest.ReportController;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.JwtTokens;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.CurrentUserGuard;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.RemoteClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=ReportController.class,properties="app.jwt-secret=report-security-tests-at-least-thirty-two-bytes")
@Import({SecurityConfiguration.class,JwtTokens.class,ApiErrors.class,ReportMvcConfiguration.class,CurrentUserGuard.class})
class ReportSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean ReportService reports;
    @MockBean ReportExporter exporter;
    @MockBean RemoteClient remote;
    @BeforeEach void identity() throws Exception {
        var period = co.edu.udistrital.acciones.m11reportes.domain.ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",java.time.Clock.systemUTC());
        lenient().when(reports.pnl(anyLong(),any())).thenReturn(new ReportService.PnlReport(7,period,"USD",java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO,0,
                new ObjectMapper().readTree("{\"userId\":7,\"positions\":[]}"),"CURRENT",false));
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\",\"DIRECTIVO\"]}"));
    }
    @Test void investorsCannotReadExecutiveDashboard() throws Exception {
        mvc.perform(get("/api/v1/reports/dashboard").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA"))))
            .andExpect(status().isForbidden());verifyNoInteractions(reports);
    }
    @Test void executiveRoleCanReadDashboard() throws Exception {
        mvc.perform(get("/api/v1/reports/dashboard").header("Authorization","Bearer "+token(7,null,List.of("DIRECTIVO"))))
            .andExpect(status().isOk());verify(reports).dashboard(any());
    }
    @Test void monthlyReportRequiresExactM8ServiceToken() throws Exception {
        String path="/internal/reports/users/7/monthly?month=2026-10";
        mvc.perform(get(path).header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization","Bearer "+token(900000008,"wrong",List.of("SISTEMA")))).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization","Bearer "+token(900000008,"m8-notificaciones",List.of("SISTEMA")))).andExpect(status().isOk());
        verifyNoInteractions(remote);
    }
    @Test void ownReportIgnoresSpoofedOwnerParameter() throws Exception {
        mvc.perform(get("/api/v1/reports/pnl?userId=8").header("X-User-Id","8").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA"))))
            .andExpect(status().isOk());verify(reports).pnl(eq(7L),any());
    }
    @Test void blockedAccountAndRevokedExecutiveRoleAreEnforcedForExistingJwt() throws Exception {
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"BLOQUEADO\",\"roles\":[\"DIRECTIVO\"]}"));
        mvc.perform(get("/api/v1/reports/pnl").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isForbidden());
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"ACTIVO\",\"roles\":[\"INVERSIONISTA\"]}"));
        mvc.perform(get("/api/v1/reports/dashboard").header("Authorization","Bearer "+token(7,null,List.of("DIRECTIVO")))).andExpect(status().isForbidden());
        verifyNoInteractions(reports);
    }
    @Test void restrictedAccountCanReadOwnReportAndUnavailableIdentityIs503() throws Exception {
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenReturn(new ObjectMapper().readTree("{\"id\":7,\"estadoUsuario\":\"OPERACIONES_RESTRINGIDAS\",\"roles\":[\"INVERSIONISTA\"]}"));
        mvc.perform(get("/api/v1/reports/pnl").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isOk());
        when(remote.get(anyString(),eq("/api/v1/users/me"),anyString(),anyMap())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        mvc.perform(get("/api/v1/reports/pnl").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isServiceUnavailable());
    }
    @Test void invalidDateOrZoneIsAClientError() throws Exception {
        mvc.perform(get("/api/v1/reports/pnl?zone=Invalid/Zone").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reports/pnl?from=invalid-date").header("Authorization","Bearer "+token(7,null,List.of("INVERSIONISTA")))).andExpect(status().isBadRequest());verifyNoInteractions(reports);
    }
    @Test void ambientCookiesSessionAndBasicCredentialsCannotAuthenticate() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new org.springframework.security.core.context.SecurityContextImpl(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                "7", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMINISTRADOR")))));
        mvc.perform(get("/api/v1/reports/pnl").session(session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reports/pnl").cookie(new jakarta.servlet.http.Cookie("access_token", "ambient-token"),
                new jakarta.servlet.http.Cookie("JSESSIONID", "ambient-session"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reports/pnl").header("Authorization", "Basic dXNlcjpwYXNz"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(reports,remote);
    }

    private String token(long id,String issuer,List<String> roles) {
        return Jwts.builder().subject(Long.toString(id)).issuer(issuer).claim("roles",roles).expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(Keys.hmacShaKeyFor("report-security-tests-at-least-thirty-two-bytes".getBytes(StandardCharsets.UTF_8))).compact();
    }
}
