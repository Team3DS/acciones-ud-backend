package co.edu.udistrital.acciones.m13administracion.infrastructure.security;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
@Component
public class JwtTokens {
    private final SecretKey key;
    private final Clock clock;
    public JwtTokens(@Value("${app.jwt-secret}") String secret, Clock clock) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)); this.clock = clock;
    }
    public Caller parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).clock(() -> Date.from(clock.instant())).build().parseSignedClaims(token).getPayload();
        if (claims.getExpiration() == null) throw new JwtException("Token sin vencimiento.");
        long id;
        try { id = Long.parseLong(claims.getSubject()); } catch (NumberFormatException ex) { throw new JwtException("Identidad inválida."); }
        if (id < 1) throw new JwtException("Identidad inválida.");
        if (!(claims.get("roles") instanceof Collection<?> values) || values.isEmpty() || values.size() > 32) throw new JwtException("Roles inválidos.");
        Set<String> roles = new HashSet<>();
        for (Object item : values) {
            if (!(item instanceof String role) || !role.matches("(?:ROLE_)?[A-Z][A-Z0-9_]{0,63}")) throw new JwtException("Roles inválidos.");
            roles.add(role.startsWith("ROLE_") ? role.substring(5) : role);
        }
        return new Caller(id, Set.copyOf(roles), claims.getIssuer(), token);
    }
    public String service(String issuer, long id) {
        Instant now = clock.instant();
        return Jwts.builder().issuer(issuer).subject(Long.toString(id)).issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(60))).claim("roles", List.of("SISTEMA")).signWith(key).compact();
    }
}
