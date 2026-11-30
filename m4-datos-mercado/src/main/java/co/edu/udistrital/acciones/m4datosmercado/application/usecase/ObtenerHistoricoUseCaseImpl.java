package co.edu.udistrital.acciones.m4datosmercado.application.usecase;

import co.edu.udistrital.acciones.m4datosmercado.application.exception.SimboloInvalidoException;
import co.edu.udistrital.acciones.m4datosmercado.application.port.in.ObtenerHistoricoUseCase;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.AlpacaMarketDataPort;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.CatalogoClientPort;
import co.edu.udistrital.acciones.m4datosmercado.application.port.out.HistoricoRepositoryPort;
import co.edu.udistrital.acciones.m4datosmercado.domain.HistoricoCotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

@Service
public class ObtenerHistoricoUseCaseImpl implements ObtenerHistoricoUseCase {

    private final HistoricoRepositoryPort historicoPort;
    private final AlpacaMarketDataPort alpacaPort;
    private final CatalogoClientPort catalogoPort;

    public ObtenerHistoricoUseCaseImpl(HistoricoRepositoryPort historicoPort, AlpacaMarketDataPort alpacaPort, CatalogoClientPort catalogoPort) {
        this.historicoPort = historicoPort;
        this.alpacaPort = alpacaPort;
        this.catalogoPort = catalogoPort;
    }

    @Override
    public List<HistoricoCotizacion> obtenerHistorico(String symbol, Instant from, Instant to, Intervalo intervalo) {
        if (from == null || to == null || intervalo == null || !from.isBefore(to)) {
            throw new IllegalArgumentException("El inicio del histórico debe ser anterior al final");
        }
        long secondsPerBar = switch (intervalo) {
            case M1 -> 60;
            case M5 -> 300;
            case M15 -> 900;
            case H1 -> 3600;
            case D1 -> 86400;
            case ONE_WEEK -> 604800;
            case ONE_MONTH -> 2678400;
            case THREE_MONTH -> 8035200;
            case ONE_YEAR -> 32140800;
        };
        Duration range = Duration.between(from, to);
        if (range.compareTo(Duration.ofSeconds(secondsPerBar * 50000)) > 0
                || range.compareTo(Duration.ofDays(3660)) > 0) {
            throw new IllegalArgumentException("El rango es demasiado amplio; selecciona un intervalo mayor o un rango menor");
        }
        if (!catalogoPort.validarSimbolo(symbol)) {
            throw new SimboloInvalidoException(symbol);
        }

        // Una fila local no acredita que todo el rango esté descargado ni que la última vela
        // haya cerrado. El proveedor es la fuente del rango completo y de sus correcciones.
        // No se mantiene una transacción de base de datos durante la llamada HTTP; saveAll
        // abre su propia transacción de escritura (antes heredaba readOnly=true).
        List<HistoricoCotizacion> fresh = alpacaPort.obtenerHistorico(symbol, from, to, intervalo);
        if (!fresh.isEmpty()) {
            historicoPort.saveAll(fresh);
        }
        return fresh;
    }
}
