package co.edu.udistrital.acciones.m1identidad.infrastructure.service;

import co.edu.udistrital.acciones.m1identidad.application.port.out.MfaNotificationPort;
import co.edu.udistrital.acciones.m1identidad.application.port.out.UserRepositoryPort;
import co.edu.udistrital.acciones.m1identidad.domain.User;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Service
public class OrderAuthorizationService {
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final DefaultRedisScript<String> CREATE =
            new DefaultRedisScript<>(
                    """
                    if redis.call('EXISTS',KEYS[4])==1 then return 'LOCKED' end
                    local prior=redis.call('GET',KEYS[1])
                    if prior then
                      local old=ARGV[6]..prior
                      if redis.call('EXISTS',old)==1 then
                        return 'EXISTING|'..prior..'|'..redis.call('HGET',old,'expires')
                      end
                    end
                    if redis.call('EXISTS',KEYS[3])==1 then return 'COOLDOWN' end
                    redis.call('HSET',KEYS[2],'digest',ARGV[1],'code',ARGV[2],'expires',ARGV[4])
                    redis.call('PEXPIRE',KEYS[2],ARGV[5])
                    redis.call('SET',KEYS[1],ARGV[3],'PX',ARGV[5])
                    redis.call('SET',KEYS[3],'1','PX',60000)
                    return 'NEW|'..ARGV[3]..'|'..ARGV[4]
                    """,
                    String.class);
    private static final DefaultRedisScript<Long> VERIFY =
            new DefaultRedisScript<>(
                    """
                    if redis.call('EXISTS',KEYS[4])==1 then return -1 end
                    if redis.call('GET',KEYS[5])==ARGV[1]..':'..ARGV[2] then return 1 end
                    if redis.call('HGET',KEYS[2],'digest')~=ARGV[1] then return 0 end
                    if redis.call('HGET',KEYS[2],'code')==ARGV[2] then
                      local ttl=redis.call('PTTL',KEYS[2])
                      if ttl<=0 then return 0 end
                      redis.call('SET',KEYS[5],ARGV[1]..':'..ARGV[2],'PX',ttl)
                      redis.call('DEL',KEYS[2],KEYS[3])
                      if redis.call('GET',KEYS[1])==ARGV[3] then redis.call('DEL',KEYS[1]) end
                      return 1
                    end
                    local n=redis.call('INCR',KEYS[3])
                    redis.call('PEXPIRE',KEYS[3],900000)
                    if n>=5 then
                      redis.call('SET',KEYS[4],'1','PX',900000)
                      redis.call('DEL',KEYS[2],KEYS[1],KEYS[3])
                      return -1
                    end
                    return 0
                    """,
                    Long.class);
    private final StringRedisTemplate redis;
    private final UserRepositoryPort users;
    private final MfaNotificationPort notifications;
    private final byte[] secret;
    private final SecureRandom random = new SecureRandom();

    public OrderAuthorizationService(
            StringRedisTemplate redis,
            UserRepositoryPort users,
            MfaNotificationPort notifications,
            JwtProperties properties) {
        this.redis = redis;
        this.users = users;
        this.notifications = notifications;
        this.secret = properties.getSecret().getBytes(StandardCharsets.UTF_8);
    }

    public Challenge challenge(long userId, String digest) {
        User user = active(userId);
        validateDigest(digest);
        String id = UUID.randomUUID().toString();
        String code = String.format(java.util.Locale.ROOT, "%06d", random.nextInt(1_000_000));
        Instant expiry = Instant.now().plus(TTL);
        String prefix = prefix(userId);
        String result =
                redis.execute(
                        CREATE,
                        List.of(
                                prefix + "digest:" + digest, prefix + "challenge:" + id,
                                prefix + "cooldown", prefix + "locked"),
                        digest,
                        hash(userId, id, digest, code),
                        id,
                        Long.toString(expiry.toEpochMilli()),
                        Long.toString(TTL.toMillis()),
                        prefix + "challenge:");
        if ("LOCKED".equals(result) || "COOLDOWN".equals(result)) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Espera antes de solicitar otro código de operación");
        }
        if (result == null || !result.contains("|")) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Autorización temporalmente no disponible");
        }
        String[] fields = result.split("\\|", 3);
        if (fields[0].equals("NEW")) {
            try {
                notifications.codigoOperacionSolicitado(userId, user.getCorreo(), code, expiry);
            } catch (RuntimeException unavailable) {
                redis.delete(List.of(prefix + "challenge:" + id, prefix + "digest:" + digest));
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "No se pudo solicitar el correo de autorización");
            }
        }
        return new Challenge(
                UUID.fromString(fields[1]), Instant.ofEpochMilli(Long.parseLong(fields[2])));
    }

    public boolean consume(long userId, UUID challengeId, String digest, String code) {
        active(userId);
        validateDigest(digest);
        if (challengeId == null || code == null || !code.matches("[0-9]{6}")) return false;
        String prefix = prefix(userId);
        Long accepted =
                redis.execute(
                        VERIFY,
                        List.of(
                                prefix + "digest:" + digest,
                                prefix + "challenge:" + challengeId,
                                prefix + "attempts",
                                prefix + "locked",
                                prefix + "approved:" + challengeId),
                        digest,
                        hash(userId, challengeId.toString(), digest, code),
                        challengeId.toString());
        if (Long.valueOf(-1).equals(accepted)) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Demasiados intentos de autorización");
        }
        return Long.valueOf(1).equals(accepted);
    }

    private User active(long userId) {
        if (userId <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        User user =
                users.findById(userId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!"ACTIVO".equals(user.getEstadoUsuario())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "La cuenta no está habilitada para operar");
        }
        return user;
    }

    private static void validateDigest(String digest) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Huella de operación inválida");
        }
    }

    private static String prefix(long user) {
        return "order-authorization:{" + user + "}:";
    }

    private String hash(long user, String id, String digest, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of()
                    .formatHex(
                            mac.doFinal(
                                    (user + ":" + id + ":" + digest + ":" + code)
                                            .getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException invalid) {
            throw new IllegalStateException("No se pudo proteger la autorización");
        }
    }

    public record Challenge(UUID challengeId, Instant expiresAt) {}
}
