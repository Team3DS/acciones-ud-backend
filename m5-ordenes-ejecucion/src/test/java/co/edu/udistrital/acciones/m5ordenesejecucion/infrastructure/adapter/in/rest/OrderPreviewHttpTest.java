package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.service.OrderPreviewService;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.GlobalExceptionHandler;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OrderPreviewHttpTest {
    private static final String BODY = """
            {"ticker":"AAPL","lado":"COMPRA","tipo":"MARKET","vigencia":"DIA","cantidad":1}
            """;
    private final OrderPreviewService service = mock(OrderPreviewService.class);

    @Test void returnsOneUncachedSnapshotWithoutInternalIdentifiersOrChallenge() throws Exception {
        var at = Instant.parse("2026-11-29T20:00:00Z");
        when(service.preview(any())).thenReturn(new OrderPreviewService.Preview("AAPL", "NASDAQ", "USD",
                new BigDecimal("103.245"), at.minusSeconds(10), "Alpaca · IEX", 10, false, true,
                "MARKET_REFERENCE", new BigDecimal("103.245"), new BigDecimal("0.02"), at.minusSeconds(3600),
                new BigDecimal("103.25"), new BigDecimal("2.07"), new BigDecimal("105.32"), at, false));
        mvc(Set.of("INVERSIONISTA")).perform(post("/api/v1/orders/preview").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.gross").value(103.25)).andExpect(jsonPath("$.commission").value(2.07))
                .andExpect(jsonPath("$.total").value(105.32)).andExpect(jsonPath("$.quoteSource").value("Alpaca · IEX"))
                .andExpect(jsonPath("$.executionPriceGuaranteed").value(false))
                .andExpect(jsonPath("$.id").doesNotExist()).andExpect(jsonPath("$.usuarioId").doesNotExist())
                .andExpect(jsonPath("$.challengeId").doesNotExist());
        verify(service).preview(new OrderPreviewService.Command("AAPL",
                co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden.COMPRA,
                co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden.MARKET,
                co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden.DIA, 1, null, null));
    }

    @ParameterizedTest @ValueSource(strings = {"ADMINISTRADOR", "DIRECTIVO", "ADMIN", "SISTEMA"})
    void rejectsOtherRolesEvenWithLegacyInvestorAssignment(String role) throws Exception {
        mvc(Set.of(role, "INVERSIONISTA")).perform(post("/api/v1/orders/preview").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVESTOR_REQUIRED"));
        verifyNoInteractions(service);
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"ticker\":\"AAPL\",\"cantidad\":0}",
            "{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"vigencia\":\"DIA\",\"cantidad\":1,\"precioLimite\":1.00001}"})
    void invalidRequestIsBadRequestBeforeReads(String body) throws Exception {
        mvc(Set.of("INVERSIONISTA")).perform(post("/api/v1/orders/preview").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void quoteFailureHasStableCodeWithoutAuthorizationChallenge() throws Exception {
        when(service.preview(any())).thenThrow(new ProteccionOrdenException(503, "QUOTE_UNAVAILABLE", "Cotización no disponible"));
        mvc(Set.of("INVERSIONISTA")).perform(post("/api/v1/orders/preview").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("QUOTE_UNAVAILABLE"))
                .andExpect(jsonPath("$.challengeId").doesNotExist());
    }

    private MockMvc mvc(Set<String> roles) {
        return MockMvcBuilders.standaloneSetup(new OrderPreviewController(service))
                .setControllerAdvice(new ProteccionOrdenExceptionHandler(), new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    public boolean supportsParameter(MethodParameter p) { return p.getParameterType() == AuthenticatedUser.class; }
                    public Object resolveArgument(MethodParameter p, ModelAndViewContainer c, NativeWebRequest r, WebDataBinderFactory b) {
                        return new AuthenticatedUser(10L, roles);
                    }
                }).build();
    }
}
