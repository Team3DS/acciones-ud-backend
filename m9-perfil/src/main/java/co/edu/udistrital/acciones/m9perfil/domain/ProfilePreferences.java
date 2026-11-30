package co.edu.udistrital.acciones.m9perfil.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record ProfilePreferences(long userId, List<String> markets, List<String> sectors,
        String defaultOrderType, Integer dailyOrderLimit, BigDecimal secondOtpThreshold,
        String zoneId, long version, Instant updatedAt) {
    public static ProfilePreferences initial(long userId) {
        return new ProfilePreferences(userId, List.of(), List.of(), "MARKET", null, null, "America/Bogota", 0, null);
    }
}
