package co.edu.udistrital.acciones.m5ordenesejecucion.application.exception;

public class OrdenAjenaException extends RuntimeException {
    public OrdenAjenaException() {
        super("No tienes permisos para realizar esta operación.");
    }
}
