package co.edu.udistrital.acciones.m9perfil.domain;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.List;

public record PreferenceUpdate(
        @NotNull @Size(max = 30) List<@Pattern(regexp = "[A-Z0-9_]{1,30}") String> markets,
        @NotNull @Size(max = 50) List<@Pattern(regexp = "[A-Z0-9_]{1,30}") String> sectors,
        @NotNull @Pattern(regexp = "MARKET|LIMIT") String defaultOrderType,
        @Min(1) @Max(10000) Integer dailyOrderLimit,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 2) BigDecimal secondOtpThreshold,
        @NotBlank String zoneId,
        @Min(0) long version) {
    public PreferenceUpdate {
        markets = markets == null ? null : markets.stream().distinct().sorted().toList();
        sectors = sectors == null ? null : sectors.stream().distinct().sorted().toList();
        if (zoneId != null) ZoneId.of(zoneId);
    }
}
