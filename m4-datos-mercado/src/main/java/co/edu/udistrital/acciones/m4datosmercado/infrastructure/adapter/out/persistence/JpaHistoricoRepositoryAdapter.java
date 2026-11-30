package co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.persistence;

import co.edu.udistrital.acciones.m4datosmercado.application.port.out.HistoricoRepositoryPort;
import co.edu.udistrital.acciones.m4datosmercado.domain.HistoricoCotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class JpaHistoricoRepositoryAdapter implements HistoricoRepositoryPort {

    private final JpaHistoricoRepository repository;

    public JpaHistoricoRepositoryAdapter(JpaHistoricoRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<HistoricoCotizacion> findBySymbolAndIntervaloAndTimestampBetween(String symbol, Intervalo intervalo, Instant from, Instant to) {
        return repository.findBySymbolAndIntervaloAndTimestampBetween(symbol, intervalo, from, to);
    }

    @Override
    @Transactional
    public void saveAll(List<HistoricoCotizacion> historicos) {
        // La tabla existente no tiene UNIQUE por serie/instante. Dos primeras cargas
        // concurrentes deben acordar UPDATE/INSERT bajo el mismo bloqueo transaccional,
        // sin mantenerlo durante HTTP y sin bloquear otras series. Orden estable evita
        // interbloqueos si un lote contiene más de una serie.
        historicos.stream().map(h -> h.getSymbol() + ":" + h.getIntervalo().name())
                .distinct().sorted().forEach(repository::bloquearSerie);
        for (HistoricoCotizacion historico : historicos) {
            // Alpaca puede completar o corregir una vela ya recibida; conservar el primer
            // cierre/volumen congelaba el histórico local mientras la sesión seguía abierta.
            int updated = repository.actualizarVela(historico.getSymbol(), historico.getIntervalo(), historico.getTimestamp(),
                    historico.getOpen(), historico.getHigh(), historico.getLow(), historico.getClose(), historico.getVolume());
            if (updated == 0) {
                repository.save(historico);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsBySymbolAndIntervaloAndTimestamp(String symbol, Intervalo intervalo, Instant timestamp) {
        return repository.existsBySymbolAndIntervaloAndTimestamp(symbol, intervalo, timestamp);
    }
}
