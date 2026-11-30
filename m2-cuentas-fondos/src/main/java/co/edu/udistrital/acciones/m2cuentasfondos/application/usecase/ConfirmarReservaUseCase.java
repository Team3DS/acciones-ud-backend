package co.edu.udistrital.acciones.m2cuentasfondos.application.usecase;

import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.Actor;
import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.ConfirmarReservaRequest;
import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.FondosConfirmadosPayload;
import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.ReservaResponse;
import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.RoutingKeys;
import co.edu.udistrital.acciones.m2cuentasfondos.application.exception.AccesoDenegadoException;
import co.edu.udistrital.acciones.m2cuentasfondos.application.exception.RecursoNoEncontradoException;
import co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.CuentaRepositoryPort;
import co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.EjecucionReservaRepositoryPort;
import co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.OutboxPort;
import co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.ReservaRepositoryPort;
import co.edu.udistrital.acciones.m2cuentasfondos.application.service.LibroMovimientos;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.Cuenta;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.EstadoReserva;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.EjecucionReserva;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.MonetaryUtil;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.Reserva;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.TipoMovimiento;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.excepcion.TransicionReservaInvalidaException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

@Service
public class ConfirmarReservaUseCase {

    public static final String PREFIJO_DEBITO = "CNF:";
    public static final String PREFIJO_LIBERACION = "CNF-LIB:";
    public static final String MONEDA = "USD";

    private final CuentaRepositoryPort cuentas;
    private final ReservaRepositoryPort reservas;
    private final LibroMovimientos libro;
    private final OutboxPort outbox;
    private final Clock clock;
    private co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.AutorizacionReservaPort authorization;
    private final EjecucionReservaRepositoryPort ejecuciones;

    public ConfirmarReservaUseCase(CuentaRepositoryPort cuentas, ReservaRepositoryPort reservas,
                                   LibroMovimientos libro, OutboxPort outbox, Clock clock,
                                   EjecucionReservaRepositoryPort ejecuciones) {
        this.cuentas = cuentas;
        this.reservas = reservas;
        this.libro = libro;
        this.outbox = outbox;
        this.clock = clock;
        this.ejecuciones = ejecuciones;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ConfirmarReservaUseCase(CuentaRepositoryPort cuentas, ReservaRepositoryPort reservas,
                                   LibroMovimientos libro, OutboxPort outbox, Clock clock,
                                   EjecucionReservaRepositoryPort ejecuciones, co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.AutorizacionReservaPort authorization) {
        this(cuentas,reservas,libro,outbox,clock,ejecuciones);
        this.authorization=authorization;
    }

    @Transactional
    public ReservaResponse ejecutar(Long reservaId, ConfirmarReservaRequest request, Actor actor) {
        BigDecimal ejecutado = MonetaryUtil.validarPositivo(request.amount());
        Reserva referencia = reservas.findById(reservaId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe la reserva " + reservaId));
        Cuenta cuenta = cuentas.findByIdForUpdate(referencia.getCuentaId())
                .orElseThrow(() -> new RecursoNoEncontradoException(
                        "No existe la cuenta de la reserva " + reservaId));
        if (!actor.puedeOperar(cuenta.getUserId())) {
            throw new AccesoDenegadoException("Solo el dueño puede confirmar esta reserva");
        }
        Reserva reserva = reservas.findByIdForUpdate(reservaId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe la reserva " + reservaId));
        if(authorization!=null && !actor.esSistema())authorization.validarProtegida(reservaId,cuenta.getUserId());

        var aplicada = ejecuciones.findByReservaIdAndExecutionId(reservaId, request.executionId());
        if (aplicada.isPresent()) {
            aplicada.get().verificarRepeticion(ejecutado, request.esFinal(), request.expectedExecutionCount());
            return respuesta(cuenta, reserva);
        }

        if (reserva.getEstado() == EstadoReserva.CONFIRMED) {
            // Compatibilidad con confirmaciones anteriores a la tabla de ejecuciones.
            return repetir(cuenta, reserva, request.executionId());
        }
        if (reserva.getEstado() != EstadoReserva.PENDING) {
            throw new TransicionReservaInvalidaException(
                    "No se puede confirmar una reserva en estado " + reserva.getEstado());
        }

        Instant ahora = Instant.now(clock);
        BigDecimal pendiente = reserva.getMontoPendiente();
        boolean cerrar = reserva.completaConEjecucion(request.esFinal(), request.expectedExecutionCount());
        BigDecimal reservado = cerrar ? pendiente : pendiente.min(ejecutado);
        boolean primera = reserva.getMontoConsumido().signum() == 0;
        cuenta.confirmarReserva(reservado, ejecutado, ahora);
        cuentas.save(cuenta);

        EjecucionReserva ejecucion = ejecuciones.save(EjecucionReserva.crear(
                reservaId, request.executionId(), ejecutado, request.esFinal(), request.expectedExecutionCount(), ahora));
        reserva.aplicarEjecucion(request.executionId(), ejecutado, request.esFinal(),
                request.expectedExecutionCount(), ahora);
        reservas.save(reserva);

        libro.registrar(cuenta, TipoMovimiento.DEBITO_COMPRA, ejecutado, TipoMovimiento.DEBITO_COMPRA.name(),
                PREFIJO_DEBITO + reserva.getId() + (primera ? "" : ":" + ejecucion.getId()),
                "Confirmación de la reserva " + reserva.getId() + " para la orden " + reserva.getOrderId());

        if (reservado.compareTo(ejecutado) > 0) {
            BigDecimal sobrante = reservado.subtract(ejecutado);
            libro.registrar(cuenta, TipoMovimiento.LIBERACION, sobrante, TipoMovimiento.LIBERACION.name(),
                    PREFIJO_LIBERACION + reserva.getId(),
                    "Liberación del sobrante de la reserva " + reserva.getId());
        }

        outbox.registrar("Reserva", reserva.getId().toString(), RoutingKeys.FONDOS_CONFIRMADOS,
                new FondosConfirmadosPayload(reserva.getId(), request.executionId(), ejecutado,
                        cuenta.getUserId(), reserva.getOrderId()));

        return respuesta(cuenta, reserva);
    }

    private ReservaResponse repetir(Cuenta cuenta, Reserva reserva, String executionId) {
        if (!Objects.equals(reserva.getExecutionId(), executionId)) {
            throw new TransicionReservaInvalidaException(
                    "La reserva " + reserva.getId() + " ya fue confirmada con otra ejecución");
        }
        return respuesta(cuenta, reserva);
    }

    private ReservaResponse respuesta(Cuenta cuenta, Reserva reserva) {
        return new ReservaResponse(reserva.getId(), reserva.getOrderId(), cuenta.getUserId(), reserva.getMonto(),
                reserva.getEstado().name(), cuenta.getSaldoDisponible(), cuenta.getSaldoReservado(),
                cuenta.getSaldoContable(), MONEDA, reserva.getCreadoEn());
    }
}
