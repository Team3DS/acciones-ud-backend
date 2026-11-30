package co.edu.udistrital.acciones.m5ordenesejecucion.testing;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.ValidacionInstrumentoPort;

import java.util.Locale;

public final class CatalogoFixture {
    private CatalogoFixture() {}

    public static ValidacionInstrumentoPort nyse() {
        return ticker ->
                new ValidacionInstrumentoPort.Instrumento(
                        1, ticker.toUpperCase(Locale.ROOT), "NYSE");
    }
}
