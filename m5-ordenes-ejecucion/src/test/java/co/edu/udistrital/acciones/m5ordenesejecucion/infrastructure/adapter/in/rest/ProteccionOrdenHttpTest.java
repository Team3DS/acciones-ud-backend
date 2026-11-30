package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.testing.PublicOrderIdsFixture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.service.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.ConfiguracionComision;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

class ProteccionOrdenHttpTest {
    @Test
    void devuelve428SinPersistirReservarNiEnviarBroker() throws Exception {
        var orders = mock(OrdenRepositoryPort.class);
        var funds = mock(FondosClientPort.class);
        var portfolio = mock(PortafolioClientPort.class);
        var broker = mock(AlpacaOrderPort.class);
        var history = mock(HistorialEstadoOrdenRepositoryPort.class);
        var outbox = mock(OutboxEventoRepositoryPort.class);
        var events = mock(PublicadorOrdenesPort.class);
        var fees = mock(ConfiguracionComisionRepositoryPort.class);
        var quotes = mock(DatosMercadoClientPort.class);
        when(quotes.cierreSesion(anyString(),any())).thenReturn(Instant.now().plusSeconds(86400));
        var policy = mock(PoliticaOrdenPort.class);
        var limit = mock(LimiteOrdenRepositoryPort.class);
        var fee = new ConfiguracionComision();
        fee.setId(1L);
        fee.setPorcentaje(new BigDecimal("0.02"));
        when(fees.findVigentePorMercado(eq("NYSE"), any())).thenReturn(Optional.of(fee));
        when(orders.findByClientOrderId(any())).thenReturn(Optional.empty());
        when(quotes.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("150"));
        when(policy.preferencias(7))
                .thenReturn(new PoliticaOrdenPort.Preferencias(10, new BigDecimal("500")));
        UUID challenge = UUID.randomUUID();
        when(policy.challenge(eq(7L), anyString()))
                .thenReturn(
                        new PoliticaOrdenPort.Challenge(challenge, Instant.now().plusSeconds(300)));
        var service =
                new CrearOrdenUseCaseImpl(
                        orders,
                        fees,
                        history,
                        outbox,
                        funds,
                        portfolio,
                        quotes,
                        broker,
                        events,
                        new ObjectMapper(),
                        new ProteccionOrdenService(policy, limit, quotes),
                        co.edu.udistrital.acciones.m5ordenesejecucion.testing.CatalogoFixture
                                .nyse(), org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.service.QueueOrderLifecycle.class));
        var controller =
                new OrdenController(
                        service,
                        mock(ConsultarOrdenUseCase.class),
                        mock(CancelarOrdenUseCase.class),
                        mock(ConfirmarEncolamientoUseCase.class), PublicOrderIdsFixture.aliases());
        var mvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setControllerAdvice(new ProteccionOrdenExceptionHandler())
                        .setCustomArgumentResolvers(
                                new HandlerMethodArgumentResolver() {
                                    public boolean supportsParameter(MethodParameter parameter) {
                                        return parameter.getParameterType()
                                                == AuthenticatedUser.class;
                                    }

                                    public Object resolveArgument(
                                            MethodParameter p,
                                            ModelAndViewContainer c,
                                            NativeWebRequest r,
                                            WebDataBinderFactory b) {
                                        return new AuthenticatedUser(7L, Set.of("INVERSIONISTA"));
                                    }
                                })
                        .build();
        UUID key = UUID.randomUUID();
        mvc.perform(
                        post("/api/v1/orders")
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":10,\"precioEstimado\":0.01}"))
                .andExpect(status().is(428))
                .andExpect(jsonPath("$.code").value("ORDER_AUTH_REQUIRED"))
                .andExpect(jsonPath("$.challengeId").value(challenge.toString()))
                .andExpect(jsonPath("$.clientOrderId").value(key.toString()))
                .andExpect(jsonPath("$.expiresAt").exists());
        verify(orders, never()).save(any());
        verifyNoInteractions(funds, portfolio, broker, history, outbox, events);
    }
}
