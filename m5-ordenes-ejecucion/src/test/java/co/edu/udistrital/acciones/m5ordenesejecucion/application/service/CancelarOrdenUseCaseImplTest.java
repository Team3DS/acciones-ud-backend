package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

class CancelarOrdenUseCaseImplTest {
    OrdenRepositoryPort orders;
    HistorialEstadoOrdenRepositoryPort history;
    OutboxEventoRepositoryPort outbox;
    FondosClientPort funds;
    PortafolioClientPort portfolio;
    AlpacaOrderPort broker;
    PublicadorOrdenesPort events;
    EjecucionOrdenRepositoryPort fills;
    CancelarOrdenUseCaseImpl service;

    @BeforeEach
    void setup() {
        orders = mock(OrdenRepositoryPort.class);
        history = mock(HistorialEstadoOrdenRepositoryPort.class);
        outbox = mock(OutboxEventoRepositoryPort.class);
        funds = mock(FondosClientPort.class);
        portfolio = mock(PortafolioClientPort.class);
        broker = mock(AlpacaOrderPort.class);
        events = mock(PublicadorOrdenesPort.class);
        fills = mock(EjecucionOrdenRepositoryPort.class);
        service =
                new CancelarOrdenUseCaseImpl(
                        orders,
                        history,
                        outbox,
                        funds,
                        portfolio,
                        broker,
                        events,
                        new ObjectMapper(),
                        fills,
                        mock(ConfirmacionEjecucionRepositoryPort.class));
    }

    @Test
    void pendienteSinBrokerSeCancelaConLaIdentidadDelDueno() {
        Orden order = order(EstadoOrden.PENDIENTE);
        order.setReservaFondosId(7L);
        service.ejecutar(5L, 42L, "Cancelada");
        assertEquals(EstadoOrden.CANCELADA, order.getEstadoOrden());
        verify(funds).liberarReserva(7L, 42L, "Cancelada");
        verifyNoInteractions(broker);
        verify(orders).save(order);
        verify(events).publicarOrdenCancelada(any(), eq(5L), eq(42L), eq("Cancelada"));
    }

    @ParameterizedTest
    @EnumSource(
            value = EstadoOrden.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"PENDIENTE", "ENVIADA", "CANCELADA"})
    void estadosFueraDePoliticaNoContactanBrokerNiLiberanReservas(EstadoOrden state) {
        Orden order = order(state);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        assertEquals(state, order.getEstadoOrden());
        verifyNoInteractions(broker, funds, portfolio, events, history, outbox);
        verify(orders, never()).save(any());
    }

    @Test
    void canceladaEsIdempotenteYUsuarioAjenoNoPuedeCancelar() {
        order(EstadoOrden.CANCELADA);
        service.ejecutar(5L, 42L, "Cancelar");
        assertThrows(IllegalArgumentException.class, () -> service.ejecutar(5L, 99L, "Cancelar"));
        verifyNoInteractions(broker, funds, portfolio, events, history, outbox);
        verify(orders, never()).save(any());
    }

    @Test
    void ordenInexistenteNoProduceEfectos() {
        assertThrows(IllegalArgumentException.class, () -> service.ejecutar(999L, 42L, "Cancelar"));
        verifyNoInteractions(broker, funds, portfolio, events, history, outbox);
    }

    @Test
    void cualquierFillLocalAunqueAunNoTengaAcksBloqueaAntesDelBroker() {
        Orden order = order(EstadoOrden.ENVIADA);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        when(fills.findByOrdenId(5L)).thenReturn(List.of(new EjecucionOrden()));
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        verifyNoInteractions(broker, funds, portfolio, events, history, outbox);
    }

    @Test
    void cancelacionBrokerCeroFillsLiberaSoloDespuesDeConfirmar() {
        Orden order = order(EstadoOrden.ENVIADA);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        order.setReservaPosicionId(8L);
        when(broker.cancelarOrden("broker-5")).thenReturn(response(0));
        service.ejecutar(5L, 42L, "Cancelada");
        var sequence = inOrder(broker, funds, portfolio, orders);
        sequence.verify(broker).cancelarOrden("broker-5");
        sequence.verify(funds).liberarReserva(7L, 42L, "Cancelada");
        sequence.verify(portfolio).liberarReserva(8L, 42L, "Cancelada");
        sequence.verify(orders).save(order);
        assertEquals(EstadoOrden.CANCELADA, order.getEstadoOrden());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void ejecucionConocidaSoloPorBrokerNoLiberaReservas(int filled) {
        Orden order = order(EstadoOrden.ENVIADA);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        when(broker.cancelarOrden("broker-5")).thenReturn(response(filled));
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        assertEquals(EstadoOrden.ENVIADA, order.getEstadoOrden());
        verify(orders, never()).save(any());
        verifyNoInteractions(funds, portfolio, events, history, outbox);
    }

    @Test
    void fillQueApareceMientrasBrokerRespondeImpideLiberar() {
        Orden order = order(EstadoOrden.ENVIADA);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        when(fills.findByOrdenId(5L)).thenReturn(List.of(), List.of(new EjecucionOrden()));
        when(broker.cancelarOrden("broker-5")).thenReturn(response(0));
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        verifyNoInteractions(funds, portfolio, events, history, outbox);
        verify(orders, never()).save(any());
    }

    @Test
    void cantidadBrokerDesconocidaOFalloNoCancelaLocalmente() {
        Orden order = order(EstadoOrden.ENVIADA);
        order.setBrokerOrderId("broker-5");
        order.setReservaFondosId(7L);
        when(broker.cancelarOrden("broker-5")).thenReturn(response(null));
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        when(broker.cancelarOrden("broker-5"))
                .thenThrow(new IllegalStateException("Broker no disponible"));
        assertThrows(IllegalStateException.class, () -> service.ejecutar(5L, 42L, "Cancelar"));
        verifyNoInteractions(funds, portfolio, events, history, outbox);
        verify(orders, never()).save(any());
    }

    private Orden order(EstadoOrden state) {
        Orden order = new Orden();
        order.setId(5L);
        order.setUsuarioId(42L);
        order.setEstadoOrden(state);
        order.setLadoOrden(LadoOrden.COMPRA);
        when(orders.findByIdForUpdate(5L)).thenReturn(Optional.of(order));
        return order;
    }

    private AlpacaOrderPort.AlpacaOrderResponse response(Integer filled) {
        return new AlpacaOrderPort.AlpacaOrderResponse(
                "broker-5", null, "canceled", "AAPL", 10, null, filled);
    }
}
