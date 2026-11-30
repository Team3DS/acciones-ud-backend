package co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out;

public interface ValidacionInstrumentoPort {
    Instrumento validar(String ticker);

    record Instrumento(long id, String symbol, String market) {}
}
