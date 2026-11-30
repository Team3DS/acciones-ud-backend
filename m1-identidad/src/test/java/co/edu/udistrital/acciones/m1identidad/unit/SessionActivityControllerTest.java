package co.edu.udistrital.acciones.m1identidad.unit;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.in.SessionActivityController;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SessionActivityControllerTest {
    @Test void onlyActiveSessionCanRenewAndUnavailableStoreReturns503() throws Exception {
        var jwt=mock(JwtService.class);var mvc=MockMvcBuilders.standaloneSetup(new SessionActivityController(jwt)).build();
        mvc.perform(post("/api/v1/auth/session/activity")).andExpect(status().isUnauthorized());
        when(jwt.renewSessionActivity("active")).thenReturn(true);
        mvc.perform(post("/api/v1/auth/session/activity").header("Authorization","Bearer active")).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/session/activity").header("Authorization","Bearer expired")).andExpect(status().isUnauthorized());
        when(jwt.renewSessionActivity("network")).thenThrow(new RedisConnectionFailureException("fixture unavailable"));
        mvc.perform(post("/api/v1/auth/session/activity").header("Authorization","Bearer network")).andExpect(status().isServiceUnavailable());
    }
}
