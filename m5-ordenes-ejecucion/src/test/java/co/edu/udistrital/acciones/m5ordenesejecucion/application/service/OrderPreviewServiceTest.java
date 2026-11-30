package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.*;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderPreviewServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-29T20:00:00Z");
    private final ValidacionInstrumentoPort catalog = mock(ValidacionInstrumentoPort.class);
    private final OrderPreviewQuotePort quotes = mock(OrderPreviewQuotePort.class);
    private final DatosMercadoClientPort market = mock(DatosMercadoClientPort.class);
    private final ConfiguracionComisionRepositoryPort commissions = mock(ConfiguracionComisionRepositoryPort.class);
    private OrderPreviewService service;

    @BeforeEach void setup() {
        service = new OrderPreviewService(catalog, quotes, market, commissions, Clock.fixed(NOW, ZoneOffset.UTC), 60);
        when(catalog.validar("AAPL")).thenReturn(new ValidacionInstrumentoPort.Instrumento(9, "AAPL", "NASDAQ"));
        quote(NOW.minusSeconds(10));
        when(market.esMercadoAbierto("NASDAQ")).thenReturn(true);
        when(commissions.findVigentePorMercado("NASDAQ", NOW)).thenReturn(Optional.of(fee("NASDAQ", "0.02", NOW.minusSeconds(3600), null)));
    }

    @Test void roundsGrossBeforeFeeAndDoesNotPublishOrPersist() {
        var preview = service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null));
        assertAll(() -> assertEquals(new BigDecimal("103.25"), preview.gross()),
                () -> assertEquals(new BigDecimal("2.07"), preview.commission()),
                () -> assertEquals(new BigDecimal("105.32"), preview.total()),
                () -> assertEquals("MARKET_REFERENCE", preview.priceBasis()),
                () -> assertEquals(new BigDecimal("103.245"), preview.pricingPrice()),
                () -> assertEquals("USD", preview.currency()),
                () -> assertEquals(10, preview.quoteAgeSeconds()),
                () -> assertFalse(preview.quoteStale()),
                () -> assertFalse(preview.executionPriceGuaranteed()),
                () -> assertEquals(NOW, preview.computedAt()));
        verify(commissions).findVigentePorMercado("NASDAQ", NOW);
        verifyNoMoreInteractions(commissions);
        verify(market).esMercadoAbierto("NASDAQ");
        verifyNoMoreInteractions(market);
    }

    @Test void limitUsesItsLimitAndSellSubtractsFee() {
        var preview = service.preview(command(TipoOrden.LIMIT, LadoOrden.VENTA, new BigDecimal("358.245"), null));
        assertEquals("LIMIT", preview.priceBasis());
        assertEquals(new BigDecimal("103.245"), preview.referencePrice());
        assertEquals(new BigDecimal("358.25"), preview.gross());
        assertEquals(new BigDecimal("7.17"), preview.commission());
        assertEquals(new BigDecimal("351.08"), preview.total());
    }

    @ParameterizedTest @EnumSource(value = TipoOrden.class, names = {"STOP_LOSS", "TAKE_PROFIT"})
    void stopThresholdIsNotUsedAsCurrentPrice(TipoOrden type) {
        var preview = service.preview(command(type, LadoOrden.COMPRA, new BigDecimal("100"), new BigDecimal("90")));
        assertEquals("MARKET_REFERENCE", preview.priceBasis());
        assertEquals(new BigDecimal("103.245"), preview.pricingPrice());
        assertEquals(new BigDecimal("105.32"), preview.total());
    }

    @Test void staleClosedMarketRemainsAnExplicitReference() {
        quote(NOW.minusSeconds(172800));
        when(market.esMercadoAbierto("NASDAQ")).thenReturn(false);
        var preview = service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null));
        assertTrue(preview.quoteStale());
        assertFalse(preview.marketOpen());
        assertEquals(172800, preview.quoteAgeSeconds());
        assertFalse(preview.executionPriceGuaranteed());
    }

    @Test void minorClockSkewIsClampedAndLargeFutureTimestampRejected() {
        quote(NOW.plusSeconds(5));
        assertEquals(0, service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null)).quoteAgeSeconds());
        quote(NOW.plusSeconds(6));
        var error = assertThrows(ProteccionOrdenException.class,
                () -> service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null)));
        assertEquals(503, error.status());
        assertEquals("QUOTE_UNAVAILABLE", error.code());
    }

    @Test void missingQuoteMetadataIsNotInvented() {
        when(quotes.latest("AAPL")).thenReturn(new OrderPreviewQuotePort.Quote("AAPL", BigDecimal.TEN, null, "Alpaca"));
        assertEquals("QUOTE_UNAVAILABLE", assertThrows(ProteccionOrdenException.class,
                () -> service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null))).code());
        verifyNoInteractions(commissions);
    }

    @Test void missingCommissionDoesNotFallBackToHistoricalRate() {
        when(commissions.findVigentePorMercado("NASDAQ", NOW)).thenReturn(Optional.empty());
        assertEquals("COMMISSION_UNAVAILABLE", assertThrows(ProteccionOrdenException.class,
                () -> service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null))).code());
    }

    @ParameterizedTest @ValueSource(strings = {"wrong-market", "future", "expired", "negative", "over-one"})
    void commissionMustBelongToMarketAndBeCurrentlyValid(String scenario) {
        var fee = switch (scenario) {
            case "wrong-market" -> fee("NYSE", "0.02", NOW.minusSeconds(1), null);
            case "future" -> fee("NASDAQ", "0.02", NOW.plusSeconds(1), null);
            case "expired" -> fee("NASDAQ", "0.02", NOW.minusSeconds(100), NOW);
            case "negative" -> fee("NASDAQ", "-0.01", NOW.minusSeconds(100), null);
            default -> fee("NASDAQ", "1.01", NOW.minusSeconds(100), null);
        };
        when(commissions.findVigentePorMercado("NASDAQ", NOW)).thenReturn(Optional.of(fee));
        assertEquals("COMMISSION_UNAVAILABLE", assertThrows(ProteccionOrdenException.class,
                () -> service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, null, null))).code());
    }

    @Test void incompatiblePricesFailBeforeExternalReads() {
        assertThrows(IllegalArgumentException.class, () -> service.preview(command(TipoOrden.MARKET, LadoOrden.COMPRA, BigDecimal.ONE, null)));
        assertThrows(IllegalArgumentException.class, () -> service.preview(command(TipoOrden.LIMIT, LadoOrden.COMPRA, null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.preview(command(TipoOrden.STOP_LOSS, LadoOrden.COMPRA, null, null)));
        verifyNoInteractions(catalog, quotes, market, commissions);
    }

    @Test void quantityAndZeroCommissionUseTheSameMonetaryPolicy() {
        var amounts = OrderPreviewAmounts.calculate(new BigDecimal("0.335"), 3, BigDecimal.ZERO, true);
        assertEquals(new BigDecimal("1.01"), amounts.gross());
        assertEquals(new BigDecimal("0.00"), amounts.commission());
        assertEquals(new BigDecimal("1.01"), amounts.total());
        assertThrows(IllegalArgumentException.class, () -> OrderPreviewAmounts.calculate(BigDecimal.TEN, 0, BigDecimal.ZERO, true));
    }

    private void quote(Instant at) {
        when(quotes.latest("AAPL")).thenReturn(new OrderPreviewQuotePort.Quote("AAPL", new BigDecimal("103.245"), at, "Alpaca · IEX"));
    }
    private static ConfiguracionComision fee(String market, String rate, Instant from, Instant until) {
        return new ConfiguracionComision(4L, market, new BigDecimal(rate), from, until, "test", null, from);
    }
    private static OrderPreviewService.Command command(TipoOrden type, LadoOrden side, BigDecimal limit, BigDecimal stop) {
        return new OrderPreviewService.Command("AAPL", side, type, VigenciaOrden.DIA, 1, limit, stop);
    }
}
