package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.OrdenAjenaException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.AlpacaOrderPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.AlpacaOrderPort.AlpacaOrderRequest;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.AlpacaOrderPort.AlpacaOrderResponse;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ConfiguracionComisionRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.FondosClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.HistorialEstadoOrdenRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OrdenRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OutboxEventoRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PortafolioClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PublicadorOrdenesPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ValidacionInstrumentoPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.ConfiguracionComision;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.EstadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.HistorialEstadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.Orden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.OutboxEvento;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoActor;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class CrearOrdenUseCaseImpl implements CrearOrdenUseCase {

    private static final Logger log = LoggerFactory.getLogger(CrearOrdenUseCaseImpl.class);

    private final OrdenRepositoryPort ordenRepository;
    private final ConfiguracionComisionRepositoryPort comisionRepository;
    private final HistorialEstadoOrdenRepositoryPort historialRepository;
    private final OutboxEventoRepositoryPort outboxRepository;
    private final FondosClientPort fondosClient;
    private final PortafolioClientPort portafolioClient;
    private final DatosMercadoClientPort datosMercadoClient;
    private final AlpacaOrderPort alpacaOrderPort;
    private final PublicadorOrdenesPort publicador;
    private final ObjectMapper objectMapper;
    private final ProteccionOrdenService proteccion;
    private final ValidacionInstrumentoPort catalogo;
    private final QueueOrderLifecycle queue;

    public CrearOrdenUseCaseImpl(
            OrdenRepositoryPort ordenRepository,
            ConfiguracionComisionRepositoryPort comisionRepository,
            HistorialEstadoOrdenRepositoryPort historialRepository,
            OutboxEventoRepositoryPort outboxRepository,
            FondosClientPort fondosClient,
            PortafolioClientPort portafolioClient,
            DatosMercadoClientPort datosMercadoClient,
            AlpacaOrderPort alpacaOrderPort,
            PublicadorOrdenesPort publicador,
            ObjectMapper objectMapper,
            ProteccionOrdenService proteccion,
            ValidacionInstrumentoPort catalogo,QueueOrderLifecycle queue) {
        this.ordenRepository = ordenRepository;
        this.comisionRepository = comisionRepository;
        this.historialRepository = historialRepository;
        this.outboxRepository = outboxRepository;
        this.fondosClient = fondosClient;
        this.portafolioClient = portafolioClient;
        this.datosMercadoClient = datosMercadoClient;
        this.alpacaOrderPort = alpacaOrderPort;
        this.publicador = publicador;
        this.objectMapper = objectMapper;
        this.proteccion = proteccion;
        this.catalogo = catalogo;
        this.queue=queue;
    }

    @Override
    public Orden ejecutar(CrearOrdenCommand comando) {
        if (comando.usuarioId() == null) throw new OrdenAjenaException();
        if (comando.usuarioId() <= 0) {
            throw new IllegalArgumentException("Los datos de la orden son inválidos");
        }
        // 1. Idempotencia: si clientOrderId ya existe, retornar orden existente
        UUID clientOrderId =
                comando.clientOrderId() != null ? comando.clientOrderId() : UUID.randomUUID();
        proteccion.bloquear(comando.usuarioId());
        Optional<Orden> existente = ordenRepository.findByClientOrderId(clientOrderId);
        if (existente.isPresent()) {
            if (comando.usuarioId() == null
                    || !Objects.equals(comando.usuarioId(), existente.get().getUsuarioId())) {
                throw new OrdenAjenaException();
            }
            return existente.get();
        }

        queue.requireAvailable();

        // 2. Validaciones de negocio según tipo de orden (SAD CK_ORDEN_PRECIOS_SEGUN_TIPO)
        if (comando.cantidad() == null
                || comando.cantidad() < 1
                || comando.ticker() == null
                || !comando.ticker().matches("[A-Za-z0-9][A-Za-z0-9.\\-]{0,9}")
                || comando.tipoOrden() == null
                || comando.ladoOrden() == null
                || comando.vigenciaOrden() == null) {
            throw new IllegalArgumentException("Los datos de la orden son inválidos");
        }
        validarPreciosSegunTipo(
                comando.tipoOrden(), comando.precioLimite(), comando.precioActivacion());

        var instrumento = catalogo.validar(comando.ticker());
        comando =
                new CrearOrdenCommand(
                        comando.usuarioId(),
                        instrumento.id(),
                        instrumento.symbol(),
                        comando.tipoOrden(),
                        comando.ladoOrden(),
                        comando.vigenciaOrden(),
                        comando.cantidad(),
                        comando.precioLimite(),
                        comando.precioActivacion(),
                        null,
                        clientOrderId,
                        comando.authorizationChallengeId(),
                        comando.authorizationCode());
        String mercado = instrumento.market();
        ConfiguracionComision comisionConfig =
                comisionRepository
                        .findVigentePorMercado(mercado, Instant.now())
                        .orElseThrow(
                                () ->
                                        new co.edu.udistrital.acciones.m5ordenesejecucion
                                                .application.exception.ProteccionOrdenException(
                                                503,
                                                "COMMISSION_UNAVAILABLE",
                                                "No hay configuración de comisión activa para el"
                                                    + " mercado: "
                                                        + mercado));

        // 4. Calcular precio estimado y comisión
        BigDecimal precioEstimado =
                comando.tipoOrden() == TipoOrden.LIMIT
                        ? comando.precioLimite()
                        : datosMercadoClient.obtenerPrecioEstimado(comando.ticker());
        if (precioEstimado == null || precioEstimado.compareTo(BigDecimal.ZERO) <= 0) {
            throw new co.edu.udistrital.acciones.m5ordenesejecucion.application.exception
                    .DatosMercadoNoDisponiblesException();
        }

        BigDecimal montoBruto =
                precioEstimado
                        .multiply(BigDecimal.valueOf(comando.cantidad()))
                        .setScale(2, RoundingMode.HALF_UP);
        BigDecimal comision =
                montoBruto
                        .multiply(comisionConfig.getPorcentaje())
                        .setScale(2, RoundingMode.HALF_UP);

        // 5. Verificar horario de mercado (SAD RF-13)
        boolean mercadoAbierto = datosMercadoClient.esMercadoAbierto(mercado);
        proteccion.validar(comando, clientOrderId, precioEstimado);

        Orden orden = new Orden();
        orden.setUsuarioId(comando.usuarioId());
        orden.setAccionId(comando.accionId());
        orden.setTicker(comando.ticker().toUpperCase());
        orden.setTipoOrden(comando.tipoOrden());
        orden.setLadoOrden(comando.ladoOrden());
        orden.setVigenciaOrden(comando.vigenciaOrden());
        orden.setConfiguracionComisionId(comisionConfig.getId());
        orden.setCantidad(comando.cantidad());
        orden.setPrecioLimite(comando.precioLimite());
        orden.setPrecioActivacion(comando.precioActivacion());
        orden.setPrecioEstimado(precioEstimado);
        orden.setClientOrderId(clientOrderId);
        orden.setCreadaEn(Instant.now());
        orden.setActualizadaEn(Instant.now());
        if(comando.vigenciaOrden()==co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden.DIA){
            Instant close=datosMercadoClient.cierreSesion(mercado,Instant.now());
            if(close==null || !close.isAfter(Instant.now()))throw new co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.DatosMercadoNoDisponiblesException();
            orden.setExpiraEn(close);
        }

        if (!mercadoAbierto) {
            // Mercado cerrado: requiere encolamiento
            orden.setEstadoOrden(EstadoOrden.PENDIENTE);
            orden.setRequiereEncolamiento(true);
            orden = ordenRepository.save(orden);
            queue.reservePending(orden,montoBruto.add(comision),comando.authorizationChallengeId()!=null && comando.authorizationCode()!=null);

            historialRepository.save(
                    HistorialEstadoOrden.registrar(
                            orden.getId(),
                            EstadoOrden.PENDIENTE,
                            TipoActor.SISTEMA,
                            null,
                            "Mercado cerrado. Orden creada requiriendo confirmación de"
                                    + " encolamiento"));

            registrarOutbox(UUID.randomUUID(), orden);
            return orden;
        }

        // Mercado abierto: procesar reservas y enviar al broker
        orden.setRequiereEncolamiento(false);
        orden.setEstadoOrden(EstadoOrden.PENDIENTE);
        orden = ordenRepository.save(orden);

        historialRepository.save(
                HistorialEstadoOrden.registrar(
                        orden.getId(),
                        EstadoOrden.PENDIENTE,
                        TipoActor.USUARIO,
                        comando.usuarioId(),
                        "Orden creada por usuario"));

        try {
            if (comando.ladoOrden() == LadoOrden.COMPRA) {
                BigDecimal montoReserva = montoBruto.add(comision);
                Long reservaFondosId =
                        fondosClient.reservarFondos(
                                String.valueOf(orden.getId()),
                                comando.usuarioId(),
                                montoReserva,
                                "RES:" + clientOrderId);
                orden.setReservaFondosId(reservaFondosId);
            } else {
                Long reservaPosicionId =
                        portafolioClient.reservarPosicion(
                                String.valueOf(orden.getId()),
                                comando.usuarioId(),
                                orden.getTicker(),
                                orden.getCantidad(),
                                "RES:" + clientOrderId);
                orden.setReservaPosicionId(reservaPosicionId);
            }

            // Enviar orden a Alpaca
            AlpacaOrderRequest alpacaReq =
                    new AlpacaOrderRequest(
                            orden.getTicker(),
                            orden.getCantidad(),
                            orden.getLadoOrden(),
                            orden.getTipoOrden(),
                            orden.getVigenciaOrden(),
                            orden.getPrecioLimite(),
                            orden.getPrecioActivacion(),
                            orden.getClientOrderId());

            AlpacaOrderResponse alpacaResp = alpacaOrderPort.enviarOrden(alpacaReq);
            orden.setBrokerOrderId(alpacaResp.id());
            orden.setEstadoOrden(EstadoOrden.ENVIADA);
            orden.setActualizadaEn(Instant.now());

            historialRepository.save(
                    HistorialEstadoOrden.registrar(
                            orden.getId(),
                            EstadoOrden.ENVIADA,
                            TipoActor.SISTEMA,
                            null,
                            alpacaResp.id().startsWith(AlpacaOrderPort.PREFIJO_PENDIENTE)
                                    ? "Alpaca aún no confirma la recepción de la orden; se"
                                            + " mantienen las reservas"
                                    : "Reserva completada y enviada a Alpaca Paper Trading con"
                                            + " brokerOrderId: "
                                            + alpacaResp.id()));

            UUID eventoCreada = UUID.randomUUID();
            registrarOutbox(eventoCreada, orden);

            publicador.publicarOrdenCreada(
                    eventoCreada,
                    orden.getId(),
                    orden.getUsuarioId(),
                    orden.getTicker(),
                    orden.getLadoOrden().name(),
                    orden.getCantidad(),
                    orden.getTipoOrden().name());

        } catch (Exception ex) {
            if (orden.getBrokerOrderId() != null && !orden.getBrokerOrderId().isBlank()) {
                // Tras recibir una referencia del broker, un fallo de registro o publicación no
                // demuestra rechazo.
                // Conservar la orden y su respaldo para el sincronizador; no emitir un evento que
                // libere las reservas.
                log.error(
                        "La orden {} conserva su envío al broker pese a un fallo al registrar o"
                                + " publicar su creación",
                        orden.getId(),
                        ex);
                return ordenRepository.save(orden);
            }
            orden.setEstadoOrden(EstadoOrden.RECHAZADA);
            orden.setActualizadaEn(Instant.now());
            historialRepository.save(
                    HistorialEstadoOrden.registrar(
                            orden.getId(),
                            EstadoOrden.RECHAZADA,
                            TipoActor.SISTEMA,
                            null,
                            "Rechazo en procesamiento: " + ex.getMessage()));

            publicador.publicarOrdenRechazada(
                    UUID.randomUUID(),
                    orden.getId(),
                    orden.getUsuarioId(),
                    "Error al reservar recursos o enviar al broker",
                    ex.getMessage());
        }

        return ordenRepository.save(orden);
    }

    private void validarPreciosSegunTipo(
            TipoOrden tipo, BigDecimal precioLimite, BigDecimal precioActivacion) {
        if (tipo == TipoOrden.MARKET) {
            if (precioLimite != null || precioActivacion != null) {
                throw new IllegalArgumentException(
                        "Orden MARKET no debe incluir precioLimite ni precioActivacion");
            }
        } else if (tipo == TipoOrden.LIMIT) {
            if (precioLimite == null || precioLimite.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(
                        "Orden LIMIT requiere precioLimite mayor a cero");
            }
            if (precioActivacion != null) {
                throw new IllegalArgumentException("Orden LIMIT no debe incluir precioActivacion");
            }
        } else if (tipo == TipoOrden.STOP_LOSS || tipo == TipoOrden.TAKE_PROFIT) {
            if (precioActivacion == null || precioActivacion.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(
                        "Orden " + tipo + " requiere precioActivacion mayor a cero");
            }
        }
    }

    /**
     * Guarda en el outbox el evento OrdenCreada con el mismo sobre y eventId que el publicador
     * directo.
     */
    private void registrarOutbox(UUID eventId, Orden orden) {
        try {
            Map<String, Object> carga =
                    EventosOrden.sobre(
                            eventId,
                            EventosOrden.ORDEN_CREADA,
                            orden.getId(),
                            EventosOrden.creada(
                                    orden.getId(),
                                    orden.getUsuarioId(),
                                    orden.getTicker(),
                                    orden.getLadoOrden().name(),
                                    orden.getCantidad(),
                                    orden.getTipoOrden().name()));
            String json = objectMapper.writeValueAsString(carga);
            outboxRepository.save(
                    OutboxEvento.crear(
                            "ORDEN", String.valueOf(orden.getId()), "OrdenCreada", json));
        } catch (Exception ignored) {
        }
    }
}
