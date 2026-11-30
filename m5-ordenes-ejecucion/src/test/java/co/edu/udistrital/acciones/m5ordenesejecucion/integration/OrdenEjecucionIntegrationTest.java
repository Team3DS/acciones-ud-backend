package co.edu.udistrital.acciones.m5ordenesejecucion.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ProcesarEjecucionUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.AlpacaOrderPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ConfiguracionComisionRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.FondosClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PortafolioClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PublicadorOrdenesPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.ConfiguracionComision;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.EstadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.Orden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.RabbitConfig;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Testcontainers
@SpringBootTest(
        properties = {
            "app.jwt.secret=m5-integration-only-secret-123456789012345678901234567890",
            "app.ejecuciones.habilitado=false"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrdenEjecucionIntegrationTest {
    @MockBean
    private co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out
                    .ValidacionInstrumentoPort
            catalogo;

    @MockBean
    private co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PoliticaOrdenPort
            policy;

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("m5_test")
                    .withUsername("test")
                    .withPassword("test");

    @Container
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);
        registry.add("app.outbox.lote", () -> "10");
        registry.add("app.outbox.intervalo-ms", () -> "500");
    }

    @Autowired private CrearOrdenUseCase crearOrdenUseCase;

    @Autowired private ProcesarEjecucionUseCase procesarEjecucionUseCase;

    @Autowired private ConfiguracionComisionRepositoryPort comisionRepository;

    @Autowired private PublicadorOrdenesPort publicador;

    @Autowired private RabbitTemplate rabbitTemplate;

    @MockBean private DatosMercadoClientPort datosMercado;

    @MockBean private PortafolioClientPort portafolio;

    @MockBean private FondosClientPort fondos;

    @MockBean private AlpacaOrderPort broker;

    @Autowired private AmqpAdmin amqpAdmin;

    @Autowired private co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OrdenRepositoryPort lockedOrders;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;
    private UUID clientOrderId;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void cupoDiarioEsAtomicoEntreDosOrdenesConcurrentes() throws Exception {
        long user = 771123L;
        when(policy.preferencias(user))
                .thenReturn(
                        new co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out
                                .PoliticaOrdenPort.Preferencias(1, null));
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> crearConCupo(user, UUID.randomUUID()));
            var second = executor.submit(() -> crearConCupo(user, UUID.randomUUID()));
            assertThat(java.util.List.of(first.get(), second.get()))
                    .containsExactlyInAnyOrder(201, 429);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM orden WHERE usuario_id=?",
                                Integer.class,
                                user))
                .isEqualTo(1);
        verify(fondos,org.mockito.Mockito.times(1)).reservarFondos(anyString(),eq(user),any(BigDecimal.class),anyString());
        verifyNoInteractions(broker);
    }

    @Test
    void repetirMismaOrdenConcurrenteNoConsumeDosCupos() throws Exception {
        long user = 771124L;
        UUID key = UUID.randomUUID();
        when(policy.preferencias(user))
                .thenReturn(
                        new co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out
                                .PoliticaOrdenPort.Preferencias(1, null));
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> crearConCupo(user, key));
            var second = executor.submit(() -> crearConCupo(user, key));
            assertThat(first.get()).isEqualTo(201);
            assertThat(second.get()).isEqualTo(201);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM orden WHERE usuario_id=?",
                                Integer.class,
                                user))
                .isEqualTo(1);
    }


    @Test void mutationLockRefreshesPreviouslyLoadedEntityAfterConcurrentCancellation() throws Exception {
        UUID key=UUID.randomUUID();long user=771125L;
        assertThat(crearConCupo(user,key)).isEqualTo(201);
        long id=jdbc.queryForObject("SELECT id FROM orden WHERE usuario_id=? AND client_order_id=?",Long.class,user,key);
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()){
            tx.executeWithoutResult(status->{
                assertThat(lockedOrders.findById(id).orElseThrow().getEstadoOrden()).isEqualTo(EstadoOrden.PENDIENTE);
                try{executor.submit(()->new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(other->jdbc.update("UPDATE orden SET estado_orden='CANCELADA' WHERE id=?",id))).get(10,TimeUnit.SECONDS);}catch(Exception ex){throw new IllegalStateException(ex);}
                assertThat(lockedOrders.findByIdForUpdate(id).orElseThrow().getEstadoOrden()).isEqualTo(EstadoOrden.CANCELADA);
            });
        }
    }
    private int crearConCupo(long user, UUID key) {
        try {
            crearOrdenUseCase.ejecutar(
                    new CrearOrdenUseCase.CrearOrdenCommand(
                            user,
                            1L,
                            "AAPL",
                            TipoOrden.MARKET,
                            LadoOrden.COMPRA,
                            VigenciaOrden.DIA,
                            1,
                            null,
                            null,
                            new BigDecimal("150.25"),
                            key));
            return 201;
        } catch (
                co.edu.udistrital.acciones.m5ordenesejecucion.application.exception
                                .ProteccionOrdenException
                        error) {
            return error.status();
        }
    }

    private String eventosEjecutados;

    @BeforeEach
    void setUp() {
        var reservationIds=new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        when(fondos.reservarFondos(anyString(),anyLong(),any(),anyString())).thenAnswer(c->reservationIds.incrementAndGet());
        org.mockito.Mockito.lenient().when(datosMercado.cierreSesion(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any())).thenReturn(java.time.Instant.now().plusSeconds(86400));
        when(catalogo.validar(anyString()))
                .thenAnswer(
                        call ->
                                new co.edu.udistrital.acciones.m5ordenesejecucion.application.port
                                        .out.ValidacionInstrumentoPort.Instrumento(
                                        1, call.getArgument(0), "NYSE"));
        when(policy.preferencias(anyLong()))
                .thenReturn(
                        new co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out
                                .PoliticaOrdenPort.Preferencias(null, null));
        clientOrderId = UUID.randomUUID();
        ConfiguracionComision comision = new ConfiguracionComision();
        comision.setMercadoCodigo("NYSE");
        comision.setPorcentaje(new BigDecimal("0.0020"));
        comision.setMotivo("Comision de prueba para el flujo de integracion de ordenes");
        comision.setVigenteDesde(Instant.now().minus(1, ChronoUnit.DAYS));
        comision.setVigenteHasta(Instant.now().plus(30, ChronoUnit.DAYS));
        comisionRepository.save(comision);
        when(datosMercado.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("150.25"));
        when(datosMercado.esMercadoAbierto("NYSE")).thenReturn(false);
        when(portafolio.actualizarPosicion(
                        anyString(),
                        anyString(),
                        eq(1L),
                        eq("AAPL"),
                        eq(LadoOrden.COMPRA),
                        eq(10),
                        any(BigDecimal.class),
                        any(Instant.class),
                        anyString()))
                .thenReturn(new BigDecimal("150.25"));
        // Observe the outbound event; M5's own queue only accepts inbound events from M2/M4/M6.
        AnonymousQueue cola = new AnonymousQueue();
        amqpAdmin.declareQueue(cola);
        amqpAdmin.declareBinding(
                BindingBuilder.bind(cola)
                        .to(new TopicExchange(RabbitConfig.EXCHANGE))
                        .with(RabbitConfig.RK_ORDEN_EJECUTADA));
        eventosEjecutados = cola.getName();
    }

    @Test
    void crearOrdenEjecutarYPublicarEvento() {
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

        Orden orden = crearOrdenUseCase.ejecutar(cmd);

        assertThat(orden).isNotNull();
        assertThat(orden.getId()).isNotNull();
        assertThat(orden.getEstadoOrden()).isEqualTo(EstadoOrden.PENDIENTE);
        assertThat(orden.getRequiereEncolamiento()).isTrue();

        UUID executionId = UUID.randomUUID();
        ProcesarEjecucionUseCase.ProcesarEjecucionCommand execCmd =
                new ProcesarEjecucionUseCase.ProcesarEjecucionCommand(
                        orden.getId(),
                        executionId.toString(),
                        null,
                        10,
                        new BigDecimal("150.25"),
                        null,
                        Instant.now());

        var ejecucion = procesarEjecucionUseCase.ejecutar(execCmd);

        assertThat(ejecucion).isNotNull();
        assertThat(ejecucion.getId()).isNotNull();
        assertThat(ejecucion.getCantidad()).isEqualTo(10);
        assertThat(ejecucion.getPrecioEjecucion()).isEqualByComparingTo("150.25");
        verify(portafolio)
                .actualizarPosicion(
                        eq(String.valueOf(orden.getId())),
                        eq(executionId.toString()),
                        eq(1L),
                        eq("AAPL"),
                        eq(LadoOrden.COMPRA),
                        eq(10),
                        eq(new BigDecimal("150.25")),
                        any(Instant.class),
                        anyString());
        var gross=new BigDecimal("1502.50");
        var rate=comisionRepository.findById(orden.getConfiguracionComisionId()).orElseThrow().getPorcentaje();
        var total=gross.add(gross.multiply(rate).setScale(2,java.math.RoundingMode.HALF_UP));
        verify(fondos).reservarFondos(eq(orden.getId().toString()),eq(1L),eq(total),eq("RES:"+clientOrderId));
        verify(fondos).confirmarReserva(eq(orden.getReservaFondosId()),eq(1L),eq(executionId.toString()),eq(gross.add(ejecucion.getComision())),eq(true),eq(1));
        verifyNoInteractions(broker);

        await().atMost(10, TimeUnit.SECONDS)
                .untilAsserted(
                        () -> {
                            Message received = rabbitTemplate.receive(eventosEjecutados);
                            assertThat(received).isNotNull();
                            String body = new String(received.getBody());
                            assertThat(body).contains("m5.orden.ejecutada");
                            assertThat(body).contains(executionId.toString());
                            assertThat(body).contains(String.valueOf(orden.getId()));
                        });
    }
}
