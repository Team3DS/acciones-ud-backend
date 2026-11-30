package co.edu.udistrital.acciones.m4datosmercado.unit;

import co.edu.udistrital.acciones.m4datosmercado.application.port.out.MarketCalendarPort;
import co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.in.rest.MarketSessionController;
import co.edu.udistrital.acciones.m4datosmercado.infrastructure.config.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MarketSessionHttpTest {
    private final MarketCalendarPort calendar = mock(MarketCalendarPort.class);
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final org.springframework.test.web.servlet.MockMvc http = MockMvcBuilders.standaloneSetup(new MarketSessionController(calendar))
            .setControllerAdvice(new GlobalExceptionHandler(json)).setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();

    @Test void serializesUtcSessionWithExpectedQueryContract() throws Exception {
        Instant at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        when(calendar.proximaSesion("NASDAQ", at)).thenReturn(new MarketCalendarPort.Session("NASDAQ", at.plusSeconds(60), at.plusSeconds(3600)));
        http.perform(get("/api/v1/market/session").param("market", "NASDAQ").param("at", at.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.market").value("NASDAQ"))
                .andExpect(jsonPath("$.openAt").value(at.plusSeconds(60).toString()))
                .andExpect(jsonPath("$.closeAt").value(at.plusSeconds(3600).toString()));
    }

    @Test void missingOrMalformedQueriesReturn400BeforeCalendarRequest() throws Exception {
        http.perform(get("/api/v1/market/session")).andExpect(status().isBadRequest());
        http.perform(get("/api/v1/market/session").param("market", "NYSE").param("at", "invalid"))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/v1/market/session").param("market", "NYSE").param("at", Instant.now().plusSeconds(367L * 86400).toString()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(calendar);
    }

    @Test void providerOutageRemains503WithoutFabricatedSession() throws Exception {
        when(calendar.proximaSesion(eq("NYSE"), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Calendario no disponible"));
        http.perform(get("/api/v1/market/session").param("market", "NYSE"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.openAt").doesNotExist());
    }
}
