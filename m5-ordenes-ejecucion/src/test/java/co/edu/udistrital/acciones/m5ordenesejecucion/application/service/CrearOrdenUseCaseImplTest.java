package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.OrdenAjenaException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.AlpacaOrderPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ConfiguracionComisionRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.FondosClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.HistorialEstadoOrdenRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OrdenRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OutboxEventoRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PortafolioClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PublicadorOrdenesPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.ConfiguracionComision;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.EstadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.Orden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class CrearOrdenUseCaseImplTest {

    @Mock OrdenRepositoryPort ordenRepository;

    @Mock ConfiguracionComisionRepositoryPort comisionRepository;

    @Mock HistorialEstadoOrdenRepositoryPort historialRepository;

    @Mock OutboxEventoRepositoryPort outboxRepository;

    @Mock FondosClientPort fondosClient;

    @Mock PortafolioClientPort portafolioClient;

    @Mock DatosMercadoClientPort datosMercadoClient;

    @Mock AlpacaOrderPort alpacaOrderPort;

    @Mock PublicadorOrdenesPort publicador;

    @Mock com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private CrearOrdenUseCaseImpl service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(datosMercadoClient.cierreSesion(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any())).thenReturn(java.time.Instant.now().plusSeconds(86400));
        service =
                new CrearOrdenUseCaseImpl(
                        ordenRepository,
                        comisionRepository,
                        historialRepository,
                        outboxRepository,
                        fondosClient,
                        portafolioClient,
                        datosMercadoClient,
                        alpacaOrderPort,
                        publicador,
                        objectMapper,
                        mock(ProteccionOrdenService.class),
                        co.edu.udistrital.acciones.m5ordenesejecucion.testing.CatalogoFixture
                                .nyse(), org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.service.QueueOrderLifecycle.class));
    }

    @Test
    void crearOrdenMercadoCerradoRequiereEncolamiento() throws Exception {
        UUID clientOrderId = UUID.randomUUID();
        when(ordenRepository.findByClientOrderId(clientOrderId)).thenReturn(Optional.empty());

        ConfiguracionComision comision = new ConfiguracionComision();
        comision.setId(1L);
        comision.setMercadoCodigo("NYSE");
        comision.setPorcentaje(new BigDecimal("0.02"));
        comision.setVigenteDesde(Instant.now());
        comision.setVigenteHasta(Instant.now().plus(30, ChronoUnit.DAYS));
        when(comisionRepository.findVigentePorMercado(eq("NYSE"), any(Instant.class)))
                .thenReturn(Optional.of(comision));
        when(datosMercadoClient.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("150.00"));
        when(datosMercadoClient.esMercadoAbierto("NYSE")).thenReturn(false);
        when(ordenRepository.save(any()))
                .thenAnswer(
                        inv -> {
                            Orden o = inv.getArgument(0);
                            o.setId(1L);
                            return o;
                        });
        when(objectMapper.writeValueAsString(any(Map.class))).thenReturn("{}");

        CrearOrdenUseCase.CrearOrdenCommand cmd =
                new CrearOrdenUseCase.CrearOrdenCommand(
                        1L,
                        1L,
                        "AAPL",
                        TipoOrden.MARKET,
                        LadoOrden.COMPRA,
                        VigenciaOrden.DIA,
                        10,
                        null,
                        null,
                        null,
                        clientOrderId);

        Orden resultado = service.ejecutar(cmd);

        assertNotNull(resultado);
        assertEquals(EstadoOrden.PENDIENTE, resultado.getEstadoOrden());
        assertTrue(Boolean.TRUE.equals(resultado.getRequiereEncolamiento()));
        verify(outboxRepository).save(any());
        verifyNoInteractions(alpacaOrderPort);
        verifyNoInteractions(fondosClient);
        verifyNoInteractions(portafolioClient);
    }

    @Test
    void claveIdempotenteAjenaSeDeniegaAntesDeRevelarLaOrdenOEjecutarEfectos() {
        UUID clave = UUID.randomUUID();
        Orden ajena = new Orden();
        ajena.setId(700L);
        ajena.setUsuarioId(99L);
        when(ordenRepository.findByClientOrderId(clave)).thenReturn(Optional.of(ajena));
        var comando =
                new CrearOrdenUseCase.CrearOrdenCommand(
                        42L,
                        1L,
                        "AAPL",
                        TipoOrden.MARKET,
                        LadoOrden.COMPRA,
                        VigenciaOrden.DIA,
                        1,
                        null,
                        null,
                        null,
                        clave);

        assertThrows(OrdenAjenaException.class, () -> service.ejecutar(comando));

        verifyNoInteractions(
                comisionRepository,
                datosMercadoClient,
                fondosClient,
                portafolioClient,
                alpacaOrderPort,
                publicador,
                historialRepository,
                outboxRepository,
                objectMapper);
        verify(ordenRepository, never()).save(any());
    }

    @Test
    void crearOrdenDuplicadaPorIdempotenciaRetornaExistente() {
        UUID clientOrderId = UUID.randomUUID();
        Orden existente = new Orden();
        existente.setId(5L);
        existente.setUsuarioId(1L);
        existente.setEstadoOrden(EstadoOrden.PENDIENTE);

        when(ordenRepository.findByClientOrderId(clientOrderId)).thenReturn(Optional.of(existente));

        CrearOrdenUseCase.CrearOrdenCommand cmd =
                new CrearOrdenUseCase.CrearOrdenCommand(
                        1L,
                        1L,
                        "AAPL",
                        TipoOrden.MARKET,
                        LadoOrden.COMPRA,
                        VigenciaOrden.DIA,
                        10,
                        null,
                        null,
                        null,
                        clientOrderId);

        Orden resultado = service.ejecutar(cmd);

        assertEquals(5L, resultado.getId());
        assertSame(existente, resultado);
        verify(ordenRepository, never()).save(any());
        verifyNoInteractions(
                comisionRepository,
                datosMercadoClient,
                fondosClient,
                portafolioClient,
                alpacaOrderPort,
                publicador,
                historialRepository,
                outboxRepository,
                objectMapper);
    }

    @Test
    void crearOrdenSinConfiguracionComisionLanzaExcepcion() {
        UUID clientOrderId = UUID.randomUUID();
        when(ordenRepository.findByClientOrderId(clientOrderId)).thenReturn(Optional.empty());
        when(comisionRepository.findVigentePorMercado(eq("NYSE"), any(Instant.class)))
                .thenReturn(Optional.empty());

        CrearOrdenUseCase.CrearOrdenCommand cmd =
                new CrearOrdenUseCase.CrearOrdenCommand(
                        1L,
                        1L,
                        "AAPL",
                        TipoOrden.MARKET,
                        LadoOrden.COMPRA,
                        VigenciaOrden.DIA,
                        10,
                        null,
                        null,
                        null,
                        clientOrderId);

        assertEquals(
                503,
                assertThrows(
                                co.edu.udistrital.acciones.m5ordenesejecucion.application.exception
                                        .ProteccionOrdenException.class,
                                () -> service.ejecutar(cmd))
                        .status());
    }
}
