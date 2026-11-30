package co.edu.udistrital.acciones.m5ordenesejecucion.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.service.QueueOrderLifecycle;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Testcontainers
class QueueLifecycleIntegrationTest {
  @Container
  static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

  static JdbcTemplate jdbc;
  static DataSourceTransactionManager manager;
  OrdenRepositoryPort orders;
  EjecucionOrdenRepositoryPort fills;
  ConfirmacionEjecucionRepositoryPort confirmations;
  FondosClientPort funds;
  PortafolioClientPort positions;
  AlpacaOrderPort broker;
  ValidacionInstrumentoPort catalog;
  PoliticaOrdenPort policy;
  DatosMercadoClientPort market;
  ConfiguracionComisionRepositoryPort fees;
  QueueOrderLifecycle lifecycle;
  UUID client;

  @BeforeAll
  static void schema() {
    var data = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
    Flyway.configure().dataSource(data).load().migrate();
    jdbc = new JdbcTemplate(data);
    manager = new DataSourceTransactionManager(data);
  }

  @BeforeEach
  void setup() {
    jdbc.update("TRUNCATE orden CASCADE");
    client = UUID.randomUUID();
    orders = mock(OrdenRepositoryPort.class);
    fills = mock(EjecucionOrdenRepositoryPort.class);
    confirmations = mock(ConfirmacionEjecucionRepositoryPort.class);
    funds = mock(FondosClientPort.class);
    positions = mock(PortafolioClientPort.class);
    broker = mock(AlpacaOrderPort.class);
    catalog = mock(ValidacionInstrumentoPort.class);
    policy = mock(PoliticaOrdenPort.class);
    market = mock(DatosMercadoClientPort.class);
    fees = mock(ConfiguracionComisionRepositoryPort.class);
    when(orders.findById(anyLong())).thenAnswer(c -> read(c.getArgument(0), false));
    when(orders.findByIdForUpdate(anyLong())).thenAnswer(c -> read(c.getArgument(0), true));
    when(orders.save(any()))
        .thenAnswer(
            c -> {
              Orden o = c.getArgument(0);
              jdbc.update(
                  "UPDATE orden SET"
                      + " estado_orden=?,broker_order_id=?,reserva_fondos_id=?,reserva_posicion_id=?,precio_estimado=?,actualizada_en=?,expira_en=?"
                      + " WHERE id=?",
                  o.getEstadoOrden().name(),
                  o.getBrokerOrderId(),
                  o.getReservaFondosId(),
                  o.getReservaPosicionId(),
                  o.getPrecioEstimado(),
                  Timestamp.from(o.getActualizadaEn()),
                  o.getExpiraEn() == null ? null : Timestamp.from(o.getExpiraEn()),
                  o.getId());
              return o;
            });
    when(fills.findByOrdenId(anyLong())).thenReturn(List.of());
    when(catalog.validar("AAPL"))
        .thenReturn(new ValidacionInstrumentoPort.Instrumento(1, "AAPL", "NYSE"));
    var fee = new ConfiguracionComision();
    fee.setId(1L);
    fee.setMercadoCodigo("NYSE");
    fee.setPorcentaje(new BigDecimal(".02"));
    when(fees.findById(1L)).thenReturn(Optional.of(fee));
    when(policy.preferencias(7L)).thenReturn(new PoliticaOrdenPort.Preferencias(null, null));
    when(market.esMercadoAbierto("NYSE")).thenReturn(true);
    when(market.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("100"));
    when(funds.montoProtegido(anyLong(), eq(7L), anyString(), any()))
        .thenReturn(new BigDecimal("1020"));
    when(funds.reservarFondos(anyString(), eq(7L), any(), anyString())).thenReturn(90L);
    when(broker.enviarOrden(any()))
        .thenReturn(
            new AlpacaOrderPort.AlpacaOrderResponse(
                "broker-1", client.toString(), "new", "AAPL", 10, null, 0));
    lifecycle =
        new QueueOrderLifecycle(
            orders,
            fills,
            confirmations,
            funds,
            positions,
            broker,
            catalog,
            policy,
            market,
            fees,
            mock(HistorialEstadoOrdenRepositoryPort.class),
            mock(OutboxEventoRepositoryPort.class),
            new ObjectMapper(),
            jdbc,
            manager);
  }

  @Test
  void pendingReservationIncludesFeeAndIsIdempotentlyBound() {
    long id = order(true);
    Orden o = read(id, false).orElseThrow();
    o.setReservaFondosId(null);
    new TransactionTemplate(manager)
        .executeWithoutResult(s -> lifecycle.reservePending(o, new BigDecimal("1020.00"), false));
    verify(funds).reservarFondos("" + id, 7L, new BigDecimal("1020.00"), "RES:" + client);
    assertThat(
            jdbc.queryForObject(
                "SELECT initial_amount FROM queue_order_policy WHERE order_id=?",
                BigDecimal.class,
                id))
        .isEqualByComparingTo("1020");
  }

  @Test
  void concurrentOpenSubmitsOnlyOnceAndClaimWasCommittedBeforeBroker() throws Exception {
    long id = order(true);
    when(broker.enviarOrden(any()))
        .thenAnswer(
            c -> {
              assertThat(
                      jdbc.queryForObject(
                          "SELECT estado_orden FROM orden WHERE id=?", String.class, id))
                  .isEqualTo("ENVIADA");
              return new AlpacaOrderPort.AlpacaOrderResponse(
                  "broker-1", client.toString(), "new", "AAPL", 10, null, 0);
            });
    try (var pool = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var one =
          pool.submit(
              () -> {
                start.await();
                lifecycle.process(id);
                return true;
              });
      var two =
          pool.submit(
              () -> {
                start.await();
                lifecycle.process(id);
                return true;
              });
      start.countDown();
      one.get(15, TimeUnit.SECONDS);
      two.get(15, TimeUnit.SECONDS);
    }
    verify(broker, times(1)).enviarOrden(any());
    assertThat(read(id, false).orElseThrow().getBrokerOrderId()).isEqualTo("broker-1");
  }

  @Test
  void gapRejectsAndReleasesBeforeBroker() {
    long id = order(true);
    when(market.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("101"));
    lifecycle.process(id);
    assertState(id, "RECHAZADA");
    verify(funds).liberarReserva(eq(90L), eq(7L), contains("supera"));
    verify(broker, never()).enviarOrden(any());
  }

  @Test
  void restrictedInstrumentRejectsAndAccountSourceOutageRetains() {
    long id = order(true);
    when(catalog.validar("AAPL"))
        .thenThrow(new ProteccionOrdenException(422, "RESTRICTED", "Restringida"));
    lifecycle.process(id);
    assertState(id, "RECHAZADA");
    verify(funds).liberarReserva(eq(90L), eq(7L), anyString());
    reset(catalog, funds);
    when(catalog.validar("AAPL"))
        .thenReturn(new ValidacionInstrumentoPort.Instrumento(1, "AAPL", "NYSE"));
    long second = order(true);
    doThrow(new ProteccionOrdenException(503, "UNAVAILABLE", "M1 unavailable"))
        .when(policy)
        .comprobarEstado(7L);
    lifecycle.process(second);
    assertState(second, "PENDIENTE");
    verifyNoInteractions(funds);
    verify(broker, never()).enviarOrden(any());
  }

  @Test
  void unconfirmedNeverSubmitsAndDayExpiryReleasesWhereasGtcRetains() {
    long id = order(false);
    lifecycle.process(id);
    verify(broker, never()).enviarOrden(any());
    jdbc.update("UPDATE orden SET expira_en=CURRENT_TIMESTAMP-INTERVAL '1 minute' WHERE id=?", id);
    lifecycle.process(id);
    assertState(id, "EXPIRADA");
    long gtc = order(false);
    jdbc.update(
        "UPDATE orden SET vigencia_orden='HASTA_CANCELACION',expira_en=NULL WHERE id=?", gtc);
    lifecycle.process(gtc);
    assertState(gtc, "PENDIENTE");
  }

  @Test
  void ambiguousSubmissionIsNeverResentAndOnlyDefinitiveAbsenceAfterLeaseReleases() {
    long id = order(true);
    when(broker.enviarOrden(any())).thenThrow(new IllegalStateException("timeout"));
    lifecycle.process(id);
    lifecycle.process(id);
    assertState(id, "ENVIADA");
    verify(funds, never()).liberarReserva(anyLong(), anyLong(), anyString());
    jdbc.update(
        "UPDATE orden SET actualizada_en=CURRENT_TIMESTAMP-INTERVAL '6 minutes' WHERE id=?", id);
    lifecycle.process(id);
    assertState(id, "ENVIADA");
    when(broker.confirmarAusencia(client)).thenReturn(true);
    lifecycle.process(id);
    assertState(id, "RECHAZADA");
    verify(broker, times(1)).enviarOrden(any());
    verify(funds, times(1)).liberarReserva(eq(90L), eq(7L), anyString());
  }

  @Test
  void terminalPartialFillDoesNotReleaseBeforeParticipantAcknowledgements() {
    long id = order(true);
    jdbc.update(
        "UPDATE orden SET estado_orden='PARCIALMENTE_EJECUTADA',broker_order_id='broker-1' WHERE"
            + " id=?",
        id);
    var fill = new EjecucionOrden();
    fill.setId(20L);
    fill.setCantidad(2);
    when(fills.findByOrdenId(id)).thenReturn(List.of(fill));
    when(broker.consultarOrden("broker-1"))
        .thenReturn(
            new AlpacaOrderPort.AlpacaOrderResponse(
                "broker-1", client.toString(), "expired", "AAPL", 10, null, 2));
    lifecycle.process(id);
    assertState(id, "PARCIALMENTE_EJECUTADA");
    verify(funds, never()).liberarReserva(anyLong(), anyLong(), anyString());
    when(confirmations.findByEjecucionIdAndServicio(eq(20L), any()))
        .thenReturn(Optional.of(mock(ConfirmacionEjecucion.class)));
    lifecycle.process(id);
    assertState(id, "EXPIRADA");
    verify(funds).liberarReserva(eq(90L), eq(7L), anyString());
  }

  @Test
  void newOtpThresholdRequiresNewAuthorizationBeforeSubmission() {
    long id = order(true);
    when(policy.preferencias(7L))
        .thenReturn(new PoliticaOrdenPort.Preferencias(null, new BigDecimal("500")));
    lifecycle.process(id);
    assertState(id, "RECHAZADA");
    verify(broker, never()).enviarOrden(any());
  }

  @Test
  void legacyConfirmedOrderRemainsUntouchedBeforeAnySourceCheck() {
    long id = order(true);
    jdbc.update("DELETE FROM queue_order_policy WHERE order_id=?", id);
    jdbc.update("UPDATE orden SET expira_en=CURRENT_TIMESTAMP-INTERVAL '2 days' WHERE id=?", id);
    lifecycle.process(id);
    assertState(id, "PENDIENTE");
    verifyNoInteractions(catalog, policy, funds, broker);
  }

  @Test
  void pausedWorkerDoesNotCallSourcesAndRequiresMaintenanceResponse() {
    long id = order(true);
    org.springframework.test.util.ReflectionTestUtils.setField(lifecycle, "enabled", false);
    lifecycle.process(id);
    lifecycle.recover();
    assertState(id, "PENDIENTE");
    verifyNoInteractions(catalog, policy, funds, broker);
    assertThatThrownBy(lifecycle::requireAvailable).isInstanceOf(ProteccionOrdenException.class);
  }

  long order(boolean confirmed) {
    jdbc.update("UPDATE orden SET reserva_fondos_id=NULL WHERE reserva_fondos_id=90");
    long created =
        jdbc.queryForObject(
            "INSERT INTO"
                + " orden(usuario_id,accion_id,ticker,tipo_orden,lado_orden,vigencia_orden,estado_orden,configuracion_comision_id,cantidad,precio_estimado,requiere_encolamiento,confirmado_encolamiento_en,client_order_id,reserva_fondos_id,expira_en,creada_en,actualizada_en)"
                + " VALUES(7,1,'AAPL','MARKET','COMPRA','DIA','PENDIENTE',1,10,100,true,?, ?,90,"
                + " CURRENT_TIMESTAMP+INTERVAL '1 day',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)"
                + " RETURNING id",
            Long.class,
            confirmed ? Timestamp.from(Instant.now()) : null,
            client = UUID.randomUUID());
    jdbc.update(
        "INSERT INTO queue_order_policy(order_id,otp_authorized,initial_amount)"
            + " VALUES(?,false,1020)",
        created);
    return created;
  }

  Optional<Orden> read(long id, boolean lock) {
    var rows =
        jdbc.queryForList("SELECT * FROM orden WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
    if (rows.isEmpty()) return Optional.empty();
    var v = rows.getFirst();
    var o = new Orden();
    o.setId(id);
    o.setUsuarioId(7L);
    o.setAccionId(1L);
    o.setTicker("AAPL");
    o.setTipoOrden(TipoOrden.MARKET);
    o.setLadoOrden(LadoOrden.COMPRA);
    o.setVigenciaOrden(VigenciaOrden.valueOf(v.get("vigencia_orden").toString()));
    o.setEstadoOrden(EstadoOrden.valueOf(v.get("estado_orden").toString()));
    o.setConfiguracionComisionId(1L);
    o.setCantidad(10);
    o.setPrecioEstimado((BigDecimal) v.get("precio_estimado"));
    o.setRequiereEncolamiento(true);
    o.setConfirmadoEncolamientoEn(
        v.get("confirmado_encolamiento_en") == null
            ? null
            : ((Timestamp) v.get("confirmado_encolamiento_en")).toInstant());
    o.setClientOrderId((UUID) v.get("client_order_id"));
    o.setBrokerOrderId((String) v.get("broker_order_id"));
    o.setReservaFondosId((Long) v.get("reserva_fondos_id"));
    o.setExpiraEn(v.get("expira_en") == null ? null : ((Timestamp) v.get("expira_en")).toInstant());
    o.setActualizadaEn(((Timestamp) v.get("actualizada_en")).toInstant());
    o.setCreadaEn(((Timestamp) v.get("creada_en")).toInstant());
    return Optional.of(o);
  }

  void assertState(long id, String state) {
    assertThat(read(id, false).orElseThrow().getEstadoOrden().name()).isEqualTo(state);
  }
}
