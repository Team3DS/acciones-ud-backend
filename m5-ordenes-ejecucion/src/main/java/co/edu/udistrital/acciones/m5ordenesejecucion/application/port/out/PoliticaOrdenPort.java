package co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface PoliticaOrdenPort {
    void comprobarEstado(long user);

    Preferencias preferencias(long user);

    Challenge challenge(long user, String digest);

    void consume(long user, UUID challenge, String digest, String code);

    record Preferencias(Integer dailyOrderLimit, BigDecimal secondOtpThreshold) {}

    record Challenge(UUID challengeId, Instant expiresAt) {}
}
