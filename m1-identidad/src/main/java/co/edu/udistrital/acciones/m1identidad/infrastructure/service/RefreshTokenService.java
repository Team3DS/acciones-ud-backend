package co.edu.udistrital.acciones.m1identidad.infrastructure.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class RefreshTokenService {
    public static final Duration SESSION_TTL = Duration.ofMinutes(30);
    private static final DefaultRedisScript<Long> STORE =
            new DefaultRedisScript<>(
                    """
                    redis.call('SET',KEYS[1],ARGV[1],'PX',ARGV[3])
                    redis.call('SET',KEYS[2],ARGV[2],'PX',ARGV[4])
                    return 1
                    """,
                    Long.class);
    private static final DefaultRedisScript<String> GET_REFRESH =
            new DefaultRedisScript<>(
                    """
                    if redis.call('EXISTS',KEYS[2])==0 then return nil end
                    return redis.call('GET',KEYS[1])
                    """,
                    String.class);
    private static final DefaultRedisScript<Long> ACTIVITY =
            new DefaultRedisScript<>(
                    """
                    if redis.call('GET',KEYS[1])~=ARGV[1] then return 0 end
                    redis.call('PEXPIRE',KEYS[1],ARGV[2])
                    return 1
                    """,
                    Long.class);
    private final StringRedisTemplate redis;

    public RefreshTokenService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void store(Long userId, String token) {
        if (userId == null || userId <= 0 || token == null || token.isBlank())
            throw new IllegalArgumentException("Sesión inválida");
        Long stored =
                redis.execute(
                        STORE,
                        List.of("refresh:" + userId, sessionKey(userId)),
                        token,
                        UUID.randomUUID().toString(),
                        Long.toString(Duration.ofDays(7).toMillis()),
                        Long.toString(SESSION_TTL.toMillis()));
        if (!Long.valueOf(1).equals(stored))
            throw new IllegalStateException("No se pudo iniciar la sesión");
    }

    public String get(Long userId) {
        return redis.execute(GET_REFRESH, List.of("refresh:" + userId, sessionKey(userId)));
    }

    public String sessionId(Long userId) {
        return redis.opsForValue().get(sessionKey(userId));
    }

    public boolean activity(Long userId, String sid) {
        return Long.valueOf(1)
                .equals(
                        redis.execute(
                                ACTIVITY,
                                List.of(sessionKey(userId)),
                                sid,
                                Long.toString(SESSION_TTL.toMillis())));
    }

    public void revoke(Long userId) {
        redis.delete(List.of("refresh:" + userId, sessionKey(userId)));
    }

    public static String sessionKey(Long userId) {
        return "session:{" + userId + "}:sid";
    }
}
