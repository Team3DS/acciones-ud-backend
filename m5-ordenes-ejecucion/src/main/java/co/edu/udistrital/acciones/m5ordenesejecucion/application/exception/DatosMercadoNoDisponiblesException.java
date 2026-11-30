package co.edu.udistrital.acciones.m5ordenesejecucion.application.exception;

/** Prevents order side effects when M4 cannot provide usable market data. */
public class DatosMercadoNoDisponiblesException extends RuntimeException {
    public DatosMercadoNoDisponiblesException() {
        super("Los datos de mercado no están disponibles temporalmente. Inténtalo de nuevo.");
    }

    public DatosMercadoNoDisponiblesException(Throwable cause) {
        super(
                "Los datos de mercado no están disponibles temporalmente. Inténtalo de nuevo.",
                cause);
    }
}
