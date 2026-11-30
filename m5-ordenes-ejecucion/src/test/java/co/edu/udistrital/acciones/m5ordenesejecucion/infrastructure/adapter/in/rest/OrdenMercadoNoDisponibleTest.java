package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.testing.PublicOrderIdsFixture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CancelarOrdenUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ConfirmarEncolamientoUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ConsultarOrdenUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.service.CrearOrdenUseCaseImpl;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.ConfiguracionComision;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.Orden;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest.RestDatosMercadoClient;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.GlobalExceptionHandler;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Real HTTP client + order use case + controller: M4 failures must not move money or send orders.
 */
class OrdenMercadoNoDisponibleTest {
    private static final String M4 = "http://m4.fixture";
    private OrdenRepositoryPort ordenes;
    private FondosClientPort fondos;
    private PortafolioClientPort portafolio;
    private AlpacaOrderPort broker;
    private HistorialEstadoOrdenRepositoryPort historial;
    private OutboxEventoRepositoryPort outbox;
    private PublicadorOrdenesPort publicador;
    private ConsultarOrdenUseCase consultas;
    private MockRestServiceServer server;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ordenes = mock(OrdenRepositoryPort.class);
        fondos = mock(FondosClientPort.class);
        portafolio = mock(PortafolioClientPort.class);
        broker = mock(AlpacaOrderPort.class);
        historial = mock(HistorialEstadoOrdenRepositoryPort.class);
        outbox = mock(OutboxEventoRepositoryPort.class);
        publicador = mock(PublicadorOrdenesPort.class);
        consultas = mock(ConsultarOrdenUseCase.class);
        var comisiones = mock(ConfiguracionComisionRepositoryPort.class);
        var comision = new ConfiguracionComision();
        comision.setId(1L);
        comision.setPorcentaje(new BigDecimal("0.0020"));
        when(comisiones.findVigentePorMercado(eq("NYSE"), any())).thenReturn(Optional.of(comision));
        when(ordenes.findByClientOrderId(any())).thenReturn(Optional.empty());
        RestTemplate http = new RestTemplate();
        server = MockRestServiceServer.bindTo(http).build();
        var service =
                new CrearOrdenUseCaseImpl(
                        ordenes,
                        comisiones,
                        historial,
                        outbox,
                        fondos,
                        portafolio,
                        new RestDatosMercadoClient(http, M4),
                        broker,
                        publicador,
                        new ObjectMapper(),
                        mock(
                                co.edu.udistrital.acciones.m5ordenesejecucion.application.service
                                        .ProteccionOrdenService.class),
                        co.edu.udistrital.acciones.m5ordenesejecucion.testing.CatalogoFixture
                                .nyse(), org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.service.QueueOrderLifecycle.class));
        var controller =
                new OrdenController(
                        service,
                        consultas,
                        mock(CancelarOrdenUseCase.class),
                        mock(ConfirmarEncolamientoUseCase.class), PublicOrderIdsFixture.aliases());
        mvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .setCustomArgumentResolvers(
                                new HandlerMethodArgumentResolver() {
                                    public boolean supportsParameter(MethodParameter parameter) {
                                        return parameter.getParameterType()
                                                == AuthenticatedUser.class;
                                    }

                                    public Object resolveArgument(
                                            MethodParameter parameter,
                                            ModelAndViewContainer container,
                                            NativeWebRequest request,
                                            WebDataBinderFactory binder) {
                                        return new AuthenticatedUser(42L, Set.of("INVERSIONISTA"));
                                    }
                                })
                        .build();
    }

    record Fallo(String nombre, boolean cotizacion, ResponseCreator respuesta) {
        public String toString() {
            return nombre;
        }
    }

    static Stream<Arguments> fallosM4() {
        List<Fallo> fallos =
                List.of(
                        new Fallo("cotizacion_http_503", true, withServiceUnavailable()),
                        new Fallo(
                                "cotizacion_timeout",
                                true,
                                withException(new SocketTimeoutException("fixture"))),
                        new Fallo(
                                "cotizacion_json_invalido",
                                true,
                                withSuccess("no-json", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "cotizacion_sin_precio",
                                true,
                                withSuccess("{}", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "cotizacion_precio_null",
                                true,
                                withSuccess("{\"price\":null}", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "cotizacion_precio_cero",
                                true,
                                withSuccess("{\"price\":0}", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "cotizacion_precio_invalido",
                                true,
                                withSuccess("{\"price\":\"NaN\"}", MediaType.APPLICATION_JSON)),
                        new Fallo("estado_http_503", false, withServiceUnavailable()),
                        new Fallo(
                                "estado_timeout",
                                false,
                                withException(new SocketTimeoutException("fixture"))),
                        new Fallo(
                                "estado_json_invalido",
                                false,
                                withSuccess("no-json", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "estado_ausente",
                                false,
                                withSuccess("{}", MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "estado_desconocido",
                                false,
                                withSuccess(
                                        "{\"estado\":\"DESCONOCIDO\"}",
                                        MediaType.APPLICATION_JSON)),
                        new Fallo(
                                "estado_tipo_invalido",
                                false,
                                withSuccess("{\"estado\":true}", MediaType.APPLICATION_JSON)));
        return fallos.stream()
                .flatMap(
                        fallo ->
                                Stream.of("COMPRA", "VENTA")
                                        .map(lado -> Arguments.of(fallo, lado)));
    }

    @ParameterizedTest(name = "{0} {1}: 503 sin reservas, broker ni persistencia")
    @MethodSource("fallosM4")
    void datosNoDisponiblesBloqueanLaOrden(Fallo fallo, String lado) throws Exception {
        if (!fallo.cotizacion()) {
            server.expect(requestTo(M4 + "/api/v1/quotes/AAPL"))
                    .andRespond(withSuccess("{\"price\":123.45}", MediaType.APPLICATION_JSON));
        }
        server.expect(
                        requestTo(
                                M4
                                        + (fallo.cotizacion()
                                                ? "/api/v1/quotes/AAPL"
                                                : "/api/v1/market/status?market=NYSE")))
                .andRespond(fallo.respuesta());
        comprobarBloqueo(lado, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPRA", "VENTA"})
    void precioDelFormularioNoPermiteOmitirLaConsultaDelMercado(String lado) throws Exception {
        server.expect(requestTo(M4 + "/api/v1/quotes/AAPL"))
                .andRespond(withSuccess("{\"price\":123.45}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(M4 + "/api/v1/market/status?market=NYSE"))
                .andRespond(withServiceUnavailable());
        comprobarBloqueo(lado, ",\"precioEstimado\":123.45");
    }

    private void comprobarBloqueo(String lado, String extra) throws Exception {
        mvc.perform(
                        post("/api/v1/orders")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"ticker\":\"AAPL\",\"lado\":\""
                                                + lado
                                                + "\",\"tipo\":\"MARKET\",\"cantidad\":1"
                                                + extra
                                                + "}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.instance").value("/api/v1/orders"));
        server.verify();
        verifyNoInteractions(fondos, portafolio, broker, historial, outbox, publicador, consultas);
        verify(ordenes, never()).save(any());
    }

    @Test
    void claveIdempotenteDeOtroUsuarioResponde403SinExponerOrdenNiFills() throws Exception {
        UUID clave = UUID.randomUUID();
        Orden ajena = new Orden();
        ajena.setId(700L);
        ajena.setUsuarioId(99L);
        ajena.setTicker("PRIVADO");
        ajena.setClientOrderId(clave);
        when(ordenes.findByClientOrderId(clave)).thenReturn(Optional.of(ajena));

        mvc.perform(
                        post("/api/v1/orders")
                                .header("Idempotency-Key", clave)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(
                        jsonPath("$.detail")
                                .value("No tienes permisos para realizar esta operación."))
                .andExpect(jsonPath("$.symbol").doesNotExist())
                .andExpect(jsonPath("$.fills").doesNotExist());
        server.verify();
        verifyNoInteractions(fondos, portafolio, broker, historial, outbox, publicador, consultas);
        verify(ordenes, never()).save(any());
    }
}
