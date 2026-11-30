package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase.CrearOrdenCommand;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

class OrdenCatalogoYPrecioTest {
    OrdenRepositoryPort orders;
    ConfiguracionComisionRepositoryPort fees;
    HistorialEstadoOrdenRepositoryPort history;
    OutboxEventoRepositoryPort outbox;
    FondosClientPort funds;
    PortafolioClientPort portfolio;
    DatosMercadoClientPort quotes;
    AlpacaOrderPort broker;
    PublicadorOrdenesPort events;
    ProteccionOrdenService protection;
    ValidacionInstrumentoPort catalog;
    CrearOrdenUseCaseImpl service;
    UUID key = UUID.randomUUID();

    @BeforeEach
    void setup() {
        orders = mock(OrdenRepositoryPort.class);
        fees = mock(ConfiguracionComisionRepositoryPort.class);
        history = mock(HistorialEstadoOrdenRepositoryPort.class);
        outbox = mock(OutboxEventoRepositoryPort.class);
        funds = mock(FondosClientPort.class);
        portfolio = mock(PortafolioClientPort.class);
        quotes = mock(DatosMercadoClientPort.class);
        when(quotes.cierreSesion(anyString(),any())).thenReturn(java.time.Instant.now().plusSeconds(86400));
        broker = mock(AlpacaOrderPort.class);
        events = mock(PublicadorOrdenesPort.class);
        protection = mock(ProteccionOrdenService.class);
        catalog = mock(ValidacionInstrumentoPort.class);
        service =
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
                        protection,
                        catalog, org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.service.QueueOrderLifecycle.class));
        when(orders.findByClientOrderId(any())).thenReturn(Optional.empty());
        when(orders.save(any()))
                .thenAnswer(
                        call -> {
                            Orden order = call.getArgument(0);
                            order.setId(55L);
                            return order;
                        });
        when(catalog.validar("MSFT"))
                .thenReturn(new ValidacionInstrumentoPort.Instrumento(77, "MSFT", "NASDAQ"));
        var config = new ConfiguracionComision();
        config.setId(2L);
        config.setPorcentaje(new BigDecimal("0.03"));
        config.setMercadoCodigo("NASDAQ");
        when(fees.findVigentePorMercado(eq("NASDAQ"), any())).thenReturn(Optional.of(config));
        when(quotes.esMercadoAbierto("NASDAQ")).thenReturn(true);
        when(quotes.obtenerPrecioEstimado("MSFT")).thenReturn(new BigDecimal("300.125"));
        when(funds.reservarFondos(anyString(), eq(7L), any(), anyString())).thenReturn(9L);
        var accepted = mock(AlpacaOrderPort.AlpacaOrderResponse.class);
        when(accepted.id()).thenReturn("broker-fixture");
        when(broker.enviarOrden(any())).thenReturn(accepted);
    }

    @Test
    void marketUsesCanonicalCatalogAndLivePriceForMarketFeeAndReservation() {
        Orden created = service.ejecutar(command(TipoOrden.MARKET, 2, null));
        assertThat(created.getAccionId()).isEqualTo(77L);
        assertThat(created.getPrecioEstimado()).isEqualByComparingTo("300.125");
        assertThat(created.getConfiguracionComisionId()).isEqualTo(2L);
        ArgumentCaptor<BigDecimal> amount = ArgumentCaptor.forClass(BigDecimal.class);
        verify(funds).reservarFondos(eq("55"), eq(7L), amount.capture(), eq("RES:" + key));
        assertThat(amount.getValue()).isEqualByComparingTo("618.26");
        verify(fees, never()).findVigentePorMercado(eq("NYSE"), any());
        verify(quotes).esMercadoAbierto("NASDAQ");
        verify(quotes, times(1)).obtenerPrecioEstimado("MSFT");
    }

    @Test
    void disabledOrRestrictedCatalogCannotCreateReserveOrSendOrder() {
        when(catalog.validar("MSFT"))
                .thenThrow(
                        new ProteccionOrdenException(
                                422, "INSTRUMENT_RESTRICCION_TEMPORAL", "No operable"));
        assertThatThrownBy(() -> service.ejecutar(command(TipoOrden.MARKET, 2, null)))
                .isInstanceOf(ProteccionOrdenException.class);
        verify(orders, never()).save(any());
        verifyNoInteractions(fees, quotes, funds, portfolio, broker, history, outbox, events);
    }

    @Test
    void missingNasdaqFeeCannotBorrowAnotherMarketsConfiguration() {
        when(fees.findVigentePorMercado(eq("NASDAQ"), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ejecutar(command(TipoOrden.MARKET, 2, null)))
                .isInstanceOf(ProteccionOrdenException.class)
                .satisfies(
                        error ->
                                assertThat(((ProteccionOrdenException) error).status())
                                        .isEqualTo(503));
        verify(fees, never()).findVigentes(any());
        verifyNoInteractions(quotes, funds, portfolio, broker, history, outbox, events);
    }

    @Test
    void limitUsesBindingLimitPriceAndIgnoresClientEstimate() {
        Orden created = service.ejecutar(command(TipoOrden.LIMIT, 2, new BigDecimal("50")));
        assertThat(created.getPrecioEstimado()).isEqualByComparingTo("50");
        verify(funds)
                .reservarFondos(eq("55"), eq(7L), eq(new BigDecimal("103.00")), eq("RES:" + key));
        verify(quotes, never()).obtenerPrecioEstimado(anyString());
    }

    @Test
    void invalidQuantityNeverQueriesCatalogOrMovesMoney() {
        assertThatThrownBy(() -> service.ejecutar(command(TipoOrden.MARKET, 0, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(
                catalog, fees, quotes, funds, portfolio, broker, history, outbox, events);
    }

    private CrearOrdenCommand command(TipoOrden type, int quantity, BigDecimal limit) {
        return new CrearOrdenCommand(
                7L,
                999L,
                "MSFT",
                type,
                LadoOrden.COMPRA,
                VigenciaOrden.DIA,
                quantity,
                limit,
                null,
                BigDecimal.ONE,
                key);
    }
}
