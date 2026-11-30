package co.edu.udistrital.acciones.m4datosmercado.infrastructure.adapter.out.persistence;

import co.edu.udistrital.acciones.m4datosmercado.domain.HistoricoCotizacion;
import co.edu.udistrital.acciones.m4datosmercado.domain.Intervalo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;

@Repository
public interface JpaHistoricoRepository extends JpaRepository<HistoricoCotizacion, Long> {

    // El bloqueo se libera al terminar la transacción y solo serializa esta serie.
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:serie, 0))", nativeQuery = true)
    int bloquearSerie(@Param("serie") String serie);

    @Query("SELECT h FROM HistoricoCotizacion h WHERE h.symbol = :symbol AND h.intervalo = :intervalo AND h.timestamp BETWEEN :from AND :to ORDER BY h.timestamp ASC")
    List<HistoricoCotizacion> findBySymbolAndIntervaloAndTimestampBetween(
            @Param("symbol") String symbol,
            @Param("intervalo") Intervalo intervalo,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Query("SELECT CASE WHEN COUNT(h) > 0 THEN true ELSE false END FROM HistoricoCotizacion h WHERE h.symbol = :symbol AND h.intervalo = :intervalo AND h.timestamp = :timestamp")
    boolean existsBySymbolAndIntervaloAndTimestamp(
            @Param("symbol") String symbol,
            @Param("intervalo") Intervalo intervalo,
            @Param("timestamp") Instant timestamp);

    @Modifying
    @Query("UPDATE HistoricoCotizacion h SET h.open = :open, h.high = :high, h.low = :low, h.close = :close, h.volume = :volume WHERE h.symbol = :symbol AND h.intervalo = :intervalo AND h.timestamp = :timestamp")
    int actualizarVela(@Param("symbol") String symbol, @Param("intervalo") Intervalo intervalo,
                       @Param("timestamp") Instant timestamp, @Param("open") BigDecimal open,
                       @Param("high") BigDecimal high, @Param("low") BigDecimal low,
                       @Param("close") BigDecimal close, @Param("volume") Long volume);
}
