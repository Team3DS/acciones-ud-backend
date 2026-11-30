package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase.CrearOrdenCommand;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.DatosMercadoClientPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.LimiteOrdenRepositoryPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.PoliticaOrdenPort;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
public class ProteccionOrdenService {
    private final PoliticaOrdenPort policy;
    private final LimiteOrdenRepositoryPort repository;
    private final DatosMercadoClientPort quotes;

    public ProteccionOrdenService(
            PoliticaOrdenPort policy,
            LimiteOrdenRepositoryPort repository,
            DatosMercadoClientPort quotes) {
        this.policy = policy;
        this.repository = repository;
        this.quotes = quotes;
    }

    public void bloquear(long user) {
        repository.bloquearUsuario(user);
    }

    public void validar(CrearOrdenCommand command, UUID clientId) {
        validar(command, clientId, null);
    }

    public void validar(CrearOrdenCommand command, UUID clientId, BigDecimal authoritativePrice) {
        policy.comprobarEstado(command.usuarioId());
        var preferences = policy.preferencias(command.usuarioId());
        if (preferences.dailyOrderLimit() != null) {
            ZoneId zone = ZoneId.of("America/Bogota");
            LocalDate today = LocalDate.now(zone);
            if (repository.contar(
                            command.usuarioId(),
                            today.atStartOfDay(zone).toInstant(),
                            today.plusDays(1).atStartOfDay(zone).toInstant())
                    >= preferences.dailyOrderLimit()) {
                throw new ProteccionOrdenException(
                        429,
                        "DAILY_ORDER_LIMIT",
                        "Ya alcanzaste el límite diario de órdenes que configuraste");
            }
        }
        boolean proof =
                command.authorizationChallengeId() != null || command.authorizationCode() != null;
        if (preferences.secondOtpThreshold() == null && !proof) return;
        BigDecimal price =
                authoritativePrice != null
                        ? authoritativePrice
                        : command.tipoOrden() == TipoOrden.LIMIT
                                ? command.precioLimite()
                                : quotes.obtenerPrecioEstimado(command.ticker());
        if (price == null || price.signum() <= 0) {
            throw new ProteccionOrdenException(
                    503, "ORDER_POLICY_UNAVAILABLE", "No pudimos verificar el importe de la orden");
        }
        if (command.precioActivacion() != null) price = price.max(command.precioActivacion());
        BigDecimal gross =
                price.multiply(BigDecimal.valueOf(command.cantidad()))
                        .setScale(2, java.math.RoundingMode.HALF_UP);
        if (!proof && gross.compareTo(preferences.secondOtpThreshold()) < 0) return;
        String digest = digest(command, clientId);
        if (!proof) {
            var challenge = policy.challenge(command.usuarioId(), digest);
            throw new ProteccionOrdenException(
                    428,
                    "ORDER_AUTH_REQUIRED",
                    "Confirma esta operación con el código enviado a tu correo",
                    challenge.challengeId(),
                    challenge.expiresAt(),
                    clientId);
        }
        if (command.authorizationChallengeId() == null
                || command.authorizationCode() == null
                || !command.authorizationCode().matches("[0-9]{6}")) {
            throw new ProteccionOrdenException(
                    422, "ORDER_AUTH_INVALID", "Ingresa el código de autorización de seis dígitos");
        }
        policy.consume(
                command.usuarioId(),
                command.authorizationChallengeId(),
                digest,
                command.authorizationCode());
    }

    public static String digest(CrearOrdenCommand c, UUID clientId) {
        String[] fields = {
            "m5-order-v1",
            String.valueOf(c.usuarioId()),
            clientId.toString(),
            String.valueOf(c.accionId()),
            c.ticker().toUpperCase(Locale.ROOT),
            c.tipoOrden().name(),
            c.ladoOrden().name(),
            c.vigenciaOrden().name(),
            String.valueOf(c.cantidad()),
            decimal(c.precioLimite()),
            decimal(c.precioActivacion())
        };
        String canonical =
                java.util.Arrays.stream(fields)
                        .map(value -> value.length() + ":" + value)
                        .collect(java.util.stream.Collectors.joining());
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String decimal(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }
}
