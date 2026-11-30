package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.*;
import java.time.Instant;
import java.util.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class QueueOrderLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(QueueOrderLifecycle.class);
  private final OrdenRepositoryPort orders;
  private final EjecucionOrdenRepositoryPort fills;
  private final ConfirmacionEjecucionRepositoryPort confirmations;
  private final FondosClientPort funds;
  private final PortafolioClientPort positions;
  private final AlpacaOrderPort broker;
  private final ValidacionInstrumentoPort catalog;
  private final PoliticaOrdenPort policy;
  private final DatosMercadoClientPort market;
  private final ConfiguracionComisionRepositoryPort commissions;
  private final HistorialEstadoOrdenRepositoryPort history;
  private final OutboxEventoRepositoryPort outbox;
  private final ObjectMapper mapper;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;

  public QueueOrderLifecycle(
      OrdenRepositoryPort orders,
      EjecucionOrdenRepositoryPort fills,
      ConfirmacionEjecucionRepositoryPort confirmations,
      FondosClientPort funds,
      PortafolioClientPort positions,
      AlpacaOrderPort broker,
      ValidacionInstrumentoPort catalog,
      PoliticaOrdenPort policy,
      DatosMercadoClientPort market,
      ConfiguracionComisionRepositoryPort commissions,
      HistorialEstadoOrdenRepositoryPort history,
      OutboxEventoRepositoryPort outbox,
      ObjectMapper mapper,
      JdbcTemplate jdbc,
      PlatformTransactionManager manager) {
    this.orders = orders;
    this.fills = fills;
    this.confirmations = confirmations;
    this.funds = funds;
    this.positions = positions;
    this.broker = broker;
    this.catalog = catalog;
    this.policy = policy;
    this.market = market;
    this.commissions = commissions;
    this.history = history;
    this.outbox = outbox;
    this.mapper = mapper;
    this.jdbc = jdbc;
    this.transaction = new TransactionTemplate(manager);
    this.transaction.setPropagationBehavior(
        org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @org.springframework.beans.factory.annotation.Value(
      "${app.queue.enabled:${M5_QUEUE_ENABLED:true}}")
  private boolean enabled = true;

  public void requireAvailable() {
    if (!enabled)
      throw new ProteccionOrdenException(
          503,
          "QUEUE_PAUSED",
          "Las órdenes están temporalmente en mantenimiento; inténtalo de nuevo en unos momentos.");
  }

  public boolean isManaged(long id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM queue_order_policy WHERE order_id=?)", Boolean.class, id));
  }

  public Orden reservePending(Orden order, BigDecimal amount, boolean authorized) {
    jdbc.update(
        "INSERT INTO queue_order_policy(order_id,otp_authorized,initial_amount) VALUES(?,?,?) ON"
            + " CONFLICT(order_id) DO NOTHING",
        order.getId(),
        authorized,
        amount);
    if (order.getLadoOrden() == LadoOrden.COMPRA)
      order.setReservaFondosId(
          funds.reservarFondos(
              order.getId().toString(),
              order.getUsuarioId(),
              amount,
              "RES:" + order.getClientOrderId()));
    else
      order.setReservaPosicionId(
          positions.reservarPosicion(
              order.getId().toString(),
              order.getUsuarioId(),
              order.getTicker(),
              order.getCantidad(),
              "RES:" + order.getClientOrderId()));
    return orders.save(order);
  }

  private volatile long recoveryAfter;

  @Scheduled(fixedDelayString = "${app.queue.recovery-delay-ms:10000}")
  public void recover() {
    if (!enabled) return;
    var ids =
        jdbc.queryForList(
            "SELECT id FROM orden WHERE estado_orden IN"
                + " ('PENDIENTE','ENVIADA','FIRMADA_COMISIONISTA','EN_EJECUCION','PARCIALMENTE_EJECUTADA')"
                + " AND id>? ORDER BY id LIMIT 100",
            Long.class,
            recoveryAfter);
    recoveryAfter = ids.isEmpty() ? 0 : ids.getLast();
    for (Long id : ids)
      try {
        process(id);
      } catch (RuntimeException ex) {
        LOG.warn("queue_order_retry orderId={} reason={}", id, ex.getClass().getSimpleName());
      }
  }

  public void process(long id) {
    if (!enabled) return;
    Orden prepared = transaction.execute(status -> prepare(id));
    if (prepared != null) {
      transaction.executeWithoutResult(
          status -> {
            var current = orders.findByIdForUpdate(id).orElseThrow();
            String pending = AlpacaOrderPort.PREFIJO_PENDIENTE + current.getClientOrderId();
            if (current.getEstadoOrden() != EstadoOrden.ENVIADA
                || !pending.equals(current.getBrokerOrderId())) return;
            AlpacaOrderPort.AlpacaOrderResponse response;
            try {
              response =
                  broker.enviarOrden(
                      new AlpacaOrderPort.AlpacaOrderRequest(
                          current.getTicker(),
                          current.getCantidad(),
                          current.getLadoOrden(),
                          current.getTipoOrden(),
                          current.getVigenciaOrden(),
                          current.getPrecioLimite(),
                          current.getPrecioActivacion(),
                          current.getClientOrderId()));
            } catch (RuntimeException uncertain) {
              LOG.warn("queue_broker_submission_unconfirmed orderId={}", id);
              return;
            }
            if (response == null || response.id() == null || response.id().isBlank()) return;
            current.setBrokerOrderId(response.id());
            current.setActualizadaEn(Instant.now());
            orders.save(current);
            event(
                current,
                "OrdenCreada",
                EventosOrden.ORDEN_CREADA,
                EventosOrden.creada(
                    current.getId(),
                    current.getUsuarioId(),
                    current.getTicker(),
                    current.getLadoOrden().name(),
                    current.getCantidad(),
                    current.getTipoOrden().name()));
          });
    } else reconcileTerminal(id);
  }

  private Orden prepare(long id) {
    Orden order = orders.findByIdForUpdate(id).orElse(null);
    if (order == null
        || order.getEstadoOrden() != EstadoOrden.PENDIENTE
        || order.getBrokerOrderId() != null
        || !fills.findByOrdenId(id).isEmpty()) return null;
    if (!isManaged(id)) return null;
    if (order.getExpiraEn() != null && !Instant.now().isBefore(order.getExpiraEn())) {
      finish(order, EstadoOrden.EXPIRADA, "La orden venció al cierre de su sesión de mercado");
      return null;
    }
    if (!Boolean.TRUE.equals(order.getRequiereEncolamiento())
        || order.getConfirmadoEncolamientoEn() == null) return null;
    try {
      var instrument = catalog.validar(order.getTicker());
      if (instrument.id() != order.getAccionId() || !instrument.symbol().equals(order.getTicker()))
        throw new ProteccionOrdenException(
            422,
            "INSTRUMENT_CHANGED",
            "La identificación de la acción cambió; crea una orden nueva");
      policy.comprobarEstado(order.getUsuarioId());
      var fee =
          commissions
              .findById(order.getConfiguracionComisionId())
              .orElseThrow(
                  () ->
                      new ProteccionOrdenException(
                          503, "FEE_UNAVAILABLE", "No está disponible la comisión original"));
      if (!instrument.market().equals(fee.getMercadoCodigo()))
        throw new ProteccionOrdenException(
            422, "MARKET_CHANGED", "El mercado de la orden no coincide con su comisión original");
      if (order.getVigenciaOrden() == VigenciaOrden.DIA && order.getExpiraEn() == null) {
        order.setExpiraEn(market.cierreSesion(instrument.market(), Instant.now()));
        orders.save(order);
      }
      if (!market.esMercadoAbierto(instrument.market())) return null;
      BigDecimal price =
          order.getTipoOrden() == TipoOrden.LIMIT
              ? order.getPrecioLimite()
              : market.obtenerPrecioEstimado(order.getTicker());
      if (price == null || price.signum() <= 0)
        throw new ProteccionOrdenException(503, "QUOTE_UNAVAILABLE", "Cotización no disponible");
      BigDecimal gross =
          price.multiply(BigDecimal.valueOf(order.getCantidad())).setScale(2, RoundingMode.HALF_UP);
      BigDecimal amount =
          gross.add(gross.multiply(fee.getPorcentaje()).setScale(2, RoundingMode.HALF_UP));
      var preferences = policy.preferencias(order.getUsuarioId());
      var authorized =
          jdbc.queryForList(
              "SELECT otp_authorized FROM queue_order_policy WHERE order_id=?", Boolean.class, id);
      if (preferences.secondOtpThreshold() != null
          && gross.compareTo(preferences.secondOtpThreshold()) >= 0
          && (authorized.isEmpty() || !authorized.getFirst()))
        throw new ProteccionOrdenException(
            422,
            "ORDER_AUTH_REQUIRED",
            "La orden requiere una nueva autorización por su importe actual; vuelve a crearla");
      if (order.getLadoOrden() == LadoOrden.COMPRA) {
        if (order.getReservaFondosId() == null)
          order = reservePending(order, amount, !authorized.isEmpty() && authorized.getFirst());
        BigDecimal held =
            funds.montoProtegido(
                order.getReservaFondosId(),
                order.getUsuarioId(),
                id + "",
                order.getClientOrderId());
        if (held == null || held.compareTo(amount) < 0)
          throw new ProteccionOrdenException(
              422,
              "PRICE_GAP",
              "El nuevo precio más comisión supera la reserva; crea una orden nueva");
      } else if (order.getReservaPosicionId() == null)
        order = reservePending(order, amount, !authorized.isEmpty() && authorized.getFirst());
      order.setPrecioEstimado(price);
      order.setBrokerOrderId(AlpacaOrderPort.PREFIJO_PENDIENTE + order.getClientOrderId());
      order.setEstadoOrden(EstadoOrden.ENVIADA);
      order.setActualizadaEn(Instant.now());
      order = orders.save(order);
      history.save(
          HistorialEstadoOrden.registrar(
              id,
              EstadoOrden.ENVIADA,
              TipoActor.SISTEMA,
              null,
              "Solicitud de envío registrada antes de contactar al broker; no se reenviará ante"
                  + " respuesta ambigua"));
      return order;
    } catch (ProteccionOrdenException rejected) {
      if (rejected.status() < 500) finish(order, EstadoOrden.RECHAZADA, rejected.getMessage());
      return null;
    }
  }

  private void reconcileTerminal(long id) {
    Orden snapshot = orders.findById(id).orElse(null);
    if (snapshot == null
        || snapshot.getBrokerOrderId() == null
        || !Set.of(
                EstadoOrden.ENVIADA,
                EstadoOrden.FIRMADA_COMISIONISTA,
                EstadoOrden.EN_EJECUCION,
                EstadoOrden.PARCIALMENTE_EJECUTADA)
            .contains(snapshot.getEstadoOrden())) return;
    var remote = broker.consultarOrden(snapshot.getBrokerOrderId());
    if (remote == null) {
      if (snapshot.getBrokerOrderId().startsWith(AlpacaOrderPort.PREFIJO_PENDIENTE)
          && snapshot.getActualizadaEn().isBefore(Instant.now().minusSeconds(300))) {
        transaction.executeWithoutResult(
            status -> {
              var order = orders.findByIdForUpdate(id).orElseThrow();
              if (order.getEstadoOrden() != EstadoOrden.ENVIADA
                  || !order.getBrokerOrderId().startsWith(AlpacaOrderPort.PREFIJO_PENDIENTE)
                  || !order.getActualizadaEn().isBefore(Instant.now().minusSeconds(300))
                  || !fills.findByOrdenId(id).isEmpty()) return;
              if (broker.confirmarAusencia(order.getClientOrderId()))
                finish(
                    order,
                    order.getExpiraEn() != null && !Instant.now().isBefore(order.getExpiraEn())
                        ? EstadoOrden.EXPIRADA
                        : EstadoOrden.RECHAZADA,
                    "El broker confirmó que no recibió el envío anterior; crea una orden nueva");
            });
      }
      return;
    }
    if (remote.status() == null
        || remote.filledQty() == null
        || !Set.of("expired", "canceled", "rejected").contains(remote.status())) return;
    transaction.executeWithoutResult(
        status -> {
          Orden order = orders.findByIdForUpdate(id).orElseThrow();
          if (!Set.of(
                  EstadoOrden.ENVIADA,
                  EstadoOrden.FIRMADA_COMISIONISTA,
                  EstadoOrden.EN_EJECUCION,
                  EstadoOrden.PARCIALMENTE_EJECUTADA)
              .contains(order.getEstadoOrden())) return;
          var local = fills.findByOrdenId(id);
          if (local.stream().mapToInt(EjecucionOrden::getCantidad).sum() != remote.filledQty())
            return;
          for (var fill : local) {
            if (confirmations
                .findByEjecucionIdAndServicio(fill.getId(), ServicioParticipante.PORTAFOLIO)
                .isEmpty()) return;
            if (order.getLadoOrden() == LadoOrden.COMPRA
                && confirmations
                    .findByEjecucionIdAndServicio(fill.getId(), ServicioParticipante.FONDOS)
                    .isEmpty()) return;
          }
          finish(
              order,
              "expired".equals(remote.status())
                  ? EstadoOrden.EXPIRADA
                  : "rejected".equals(remote.status())
                      ? EstadoOrden.RECHAZADA
                      : EstadoOrden.CANCELADA,
              "Cierre confirmado por el broker: " + remote.status());
        });
  }

  private void finish(Orden order, EstadoOrden state, String reason) {
    if (order.getReservaFondosId() != null)
      funds.liberarReserva(order.getReservaFondosId(), order.getUsuarioId(), reason);
    if (order.getReservaPosicionId() != null)
      positions.liberarReserva(order.getReservaPosicionId(), order.getUsuarioId(), reason);
    order.setEstadoOrden(state);
    order.setActualizadaEn(Instant.now());
    orders.save(order);
    history.save(
        HistorialEstadoOrden.registrar(order.getId(), state, TipoActor.SISTEMA, null, reason));
    if (state == EstadoOrden.RECHAZADA)
      event(
          order,
          "OrdenRechazada",
          EventosOrden.ORDEN_RECHAZADA,
          EventosOrden.rechazada(order.getId(), order.getUsuarioId(), reason, null));
    else
      event(
          order,
          "OrdenCancelada",
          EventosOrden.ORDEN_CANCELADA,
          EventosOrden.cancelada(order.getId(), order.getUsuarioId(), reason));
  }

  private void event(Orden order, String type, String routing, Map<String, Object> body) {
    try {
      UUID id =
          UUID.nameUUIDFromBytes(
              (order.getClientOrderId() + ":" + order.getEstadoOrden() + ":" + type)
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8));
      outbox.save(
          OutboxEvento.crear(
              "ORDEN",
              order.getId().toString(),
              type,
              mapper.writeValueAsString(EventosOrden.sobre(id, routing, order.getId(), body))));
    } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
      throw new IllegalStateException("No se pudo registrar la notificación", ex);
    }
  }
}
