package co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out;

import java.math.BigDecimal;

public interface DatosMercadoClientPort {
    boolean esMercadoAbierto(String market);
    BigDecimal obtenerPrecioEstimado(String symbol);
    default java.time.Instant cierreSesion(String market,java.time.Instant at){throw new IllegalStateException("No fue posible verificar el cierre de la sesión");}
}
