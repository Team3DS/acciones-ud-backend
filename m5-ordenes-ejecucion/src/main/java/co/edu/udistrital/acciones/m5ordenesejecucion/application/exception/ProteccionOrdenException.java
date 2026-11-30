package co.edu.udistrital.acciones.m5ordenesejecucion.application.exception;

import java.time.Instant;
import java.util.UUID;

public class ProteccionOrdenException extends RuntimeException {
    private final int status;
    private final String code;
    private final UUID challengeId;
    private final Instant expiresAt;
    private final UUID clientOrderId;

    public ProteccionOrdenException(int status, String code, String message) {
        this(status, code, message, null, null, null);
    }

    public ProteccionOrdenException(
            int status,
            String code,
            String message,
            UUID challengeId,
            Instant expiresAt,
            UUID clientOrderId) {
        super(message);
        this.status = status;
        this.code = code;
        this.challengeId = challengeId;
        this.expiresAt = expiresAt;
        this.clientOrderId = clientOrderId;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public UUID challengeId() {
        return challengeId;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public UUID clientOrderId() {
        return clientOrderId;
    }
}
