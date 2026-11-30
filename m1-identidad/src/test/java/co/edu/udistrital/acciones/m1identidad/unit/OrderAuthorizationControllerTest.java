package co.edu.udistrital.acciones.m1identidad.unit;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.in.OrderAuthorizationController;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.OrderAuthorizationService;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

class OrderAuthorizationControllerTest {
    @Test
    void rechazaUsuarioNormalYOtroServicioAunqueTenganFirmaValida() throws Exception {
        String secret = "fixture-order-authorization-controller-secret-12345678901234567890";
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        var service = mock(OrderAuthorizationService.class);
        var mvc =
                MockMvcBuilders.standaloneSetup(
                                new OrderAuthorizationController(
                                        service, new JwtService(properties)))
                        .build();
        for (String issuer : List.of("m8-notificaciones", "m5-ordenes-ejecucion")) {
            String token =
                    Jwts.builder()
                            .subject(issuer.startsWith("m8") ? "900000008" : "7")
                            .issuer(issuer)
                            .expiration(Date.from(Instant.now().plusSeconds(60)))
                            .claim("roles", List.of("SISTEMA"))
                            .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)))
                            .compact();
            mvc.perform(
                            post("/internal/order-authorizations/7/challenge")
                                    .header("Authorization", "Bearer " + token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"orderDigest\":\"" + "a".repeat(64) + "\"}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }
}
