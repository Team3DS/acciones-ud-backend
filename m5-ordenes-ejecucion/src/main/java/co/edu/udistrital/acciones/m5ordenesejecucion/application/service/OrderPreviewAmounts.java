package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Matches the current create-order reservation arithmetic, without reserving any funds. */
public final class OrderPreviewAmounts {
    private OrderPreviewAmounts() {}

    public static Amounts calculate(BigDecimal price, int quantity, BigDecimal rate, boolean buy) {
        if (price == null || price.signum() <= 0 || quantity < 1 || rate == null
                || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Precio, cantidad o comisión inválidos");
        }
        BigDecimal gross = price.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal commission = gross.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        return new Amounts(gross, commission, buy ? gross.add(commission) : gross.subtract(commission));
    }

    public record Amounts(BigDecimal gross, BigDecimal commission, BigDecimal total) {}
}
