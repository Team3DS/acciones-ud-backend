package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ConfiguracionComisionRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.OrderPreviewQuotePort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ValidacionInstrumentoPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Service
public class OrderPreviewService {
    private final ValidacionInstrumentoPort catalog;
    private final OrderPreviewQuotePort quotes;
    private final DatosMercadoClientPort market;
    private final ConfiguracionComisionRepositoryPort commissions;
    private final Clock clock;
    private final long staleAfterSeconds;

    @Autowired
    public OrderPreviewService(ValidacionInstrumentoPort catalog, OrderPreviewQuotePort quotes,
            DatosMercadoClientPort market, ConfiguracionComisionRepositoryPort commissions,
            @Value("${app.order-preview.stale-after-seconds:60}") long staleAfterSeconds) {
        this(catalog, quotes, market, commissions, Clock.systemUTC(), staleAfterSeconds);
    }

    OrderPreviewService(ValidacionInstrumentoPort catalog, OrderPreviewQuotePort quotes,
            DatosMercadoClientPort market, ConfiguracionComisionRepositoryPort commissions,
            Clock clock, long staleAfterSeconds) {
        if (staleAfterSeconds < 1) throw new IllegalArgumentException("Invalid preview freshness interval");
        this.catalog = catalog;
        this.quotes = quotes;
        this.market = market;
        this.commissions = commissions;
        this.clock = clock;
        this.staleAfterSeconds = staleAfterSeconds;
    }

    /** A price snapshot only: no order, authorization challenge, reservation, or broker call. */
    @Transactional(readOnly = true)
    public Preview preview(Command command) {
        validate(command);
        var instrument = catalog.validar(command.ticker());
        var quote = quotes.latest(instrument.symbol());
        boolean open = market.esMercadoAbierto(instrument.market());
        Instant now = clock.instant();
        if (quote == null || !instrument.symbol().equals(quote.symbol()) || quote.price() == null
                || quote.price().signum() <= 0 || quote.timestamp() == null || quote.timestamp().isAfter(now.plusSeconds(5))
                || quote.source() == null || quote.source().isBlank()) {
            throw new ProteccionOrdenException(503, "QUOTE_UNAVAILABLE", "No pudimos obtener una cotización verificable");
        }
        var fee = commissions.findVigentePorMercado(instrument.market(), now)
                .orElseThrow(OrderPreviewService::commissionUnavailable);
        if (!instrument.market().equals(fee.getMercadoCodigo()) || !fee.estaVigente(now)
                || fee.getPorcentaje() == null || fee.getPorcentaje().signum() < 0
                || fee.getPorcentaje().compareTo(BigDecimal.ONE) > 0) throw commissionUnavailable();
        boolean limit = command.tipo() == TipoOrden.LIMIT;
        BigDecimal pricingPrice = limit ? command.precioLimite() : quote.price();
        var amounts = OrderPreviewAmounts.calculate(pricingPrice, command.cantidad(), fee.getPorcentaje(),
                command.lado() == LadoOrden.COMPRA);
        long age = Math.max(0, Duration.between(quote.timestamp(), now).getSeconds());
        return new Preview(instrument.symbol(), instrument.market(), "USD", quote.price(), quote.timestamp(),
                quote.source(), age, age > staleAfterSeconds, open, limit ? "LIMIT" : "MARKET_REFERENCE", pricingPrice,
                fee.getPorcentaje(), fee.getVigenteDesde(), amounts.gross(), amounts.commission(), amounts.total(), now, false);
    }

    private static ProteccionOrdenException commissionUnavailable() {
        return new ProteccionOrdenException(503, "COMMISSION_UNAVAILABLE", "No hay una comisión vigente verificable para este mercado");
    }

    private static void validate(Command command) {
        if (command == null || command.ticker() == null || !command.ticker().matches("[A-Za-z0-9][A-Za-z0-9.\\-]{0,9}")
                || command.tipo() == null || command.lado() == null || command.vigencia() == null || command.cantidad() < 1) {
            throw new IllegalArgumentException("Los datos de la previsualización son inválidos");
        }
        BigDecimal limit = command.precioLimite(), stop = command.precioActivacion();
        if (limit != null && limit.signum() <= 0 || stop != null && stop.signum() <= 0
                || command.tipo() == TipoOrden.MARKET && (limit != null || stop != null)
                || command.tipo() == TipoOrden.LIMIT && (limit == null || stop != null)
                || (command.tipo() == TipoOrden.STOP_LOSS || command.tipo() == TipoOrden.TAKE_PROFIT) && stop == null) {
            throw new IllegalArgumentException("Los precios no corresponden al tipo de orden");
        }
    }

    public record Command(String ticker, LadoOrden lado, TipoOrden tipo, VigenciaOrden vigencia, int cantidad,
                          BigDecimal precioLimite, BigDecimal precioActivacion) {}

    public record Preview(String symbol, String market, String currency, BigDecimal referencePrice,
                          Instant quoteTimestamp, String quoteSource, long quoteAgeSeconds, boolean quoteStale,
                          boolean marketOpen, String priceBasis, BigDecimal pricingPrice, BigDecimal commissionRate,
                          Instant commissionValidFrom, BigDecimal gross, BigDecimal commission, BigDecimal total,
                          Instant computedAt, boolean executionPriceGuaranteed) {}
}
