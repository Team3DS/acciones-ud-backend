package co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;

public interface OrderPreviewQuotePort {
    Quote latest(String symbol);

    record Quote(String symbol, BigDecimal price, Instant timestamp, String source) {}
}
