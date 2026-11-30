package co.edu.udistrital.acciones.m1identidad.infrastructure.service;

import co.edu.udistrital.acciones.m1identidad.domain.Rol;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.UsuarioRolJpaRepository;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import javax.crypto.SecretKey;

@Service
public class JwtService {
    private final SecretKey key;
    private final long accessTtlSeconds;
    private final UsuarioRolJpaRepository roles;
    private final RefreshTokenService sessions;

    public JwtService(JwtProperties props) {
        this(props, null);
    }

    public JwtService(JwtProperties props, UsuarioRolJpaRepository roles) {
        this(props, roles, null);
    }

    @Autowired
    public JwtService(
            JwtProperties props, UsuarioRolJpaRepository roles, RefreshTokenService sessions) {
        this.key = Keys.hmacShaKeyFor(props.getSecret().getBytes(StandardCharsets.UTF_8));
        this.accessTtlSeconds = props.getAccessTtlSeconds();
        this.roles = roles;
        this.sessions = sessions;
    }

    public String generateAccessToken(Long userId) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTtlSeconds);
        String sid =
                sessions == null
                        ? java.util.UUID.randomUUID().toString()
                        : sessions.sessionId(userId);
        if (!validSid(sid)) throw inactive();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .claim("roles", rolesDe(userId))
                .claim("sid", sid)
                .signWith(key)
                .compact();
    }

    /**
     * Roles humanos compartidos por el JWT y el perfil. Los gestores no reciben INVERSIONISTA,
     * aunque una asignación antigua conserve ambos roles. Los usuarios sin rol gestor conservan
     * el acceso de inversionista por defecto. Los tokens internos se firman por separado.
     */
    public List<String> rolesDe(Long userId) {
        Set<String> asignados = new TreeSet<>();
        if (roles != null) {
            asignados.addAll(roles.findRolesByUsuarioId(userId));
        }
        boolean gestor = asignados.contains(Rol.ADMINISTRADOR.name())
                || asignados.contains(Rol.DIRECTIVO.name()) || asignados.contains("ADMIN");
        if (gestor) {
            asignados.remove(Rol.INVERSIONISTA.name());
        } else {
            asignados.add(Rol.INVERSIONISTA.name());
        }
        return List.copyOf(asignados);
    }

    public Long parseUserId(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        Long user = Long.valueOf(claims.getSubject());
        checkSession(claims, user);
        return user;
    }

    public boolean isNotificationServiceToken(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return "900000008".equals(claims.getSubject())
                && "m8-notificaciones".equals(claims.getIssuer())
                && claims.getExpiration() != null
                && claims.get("roles") instanceof List<?> serviceRoles
                && serviceRoles.contains("SISTEMA");
    }

    public boolean hasRole(String token, String role) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        if (claims.get("roles") instanceof List<?> assigned && assigned.contains("SISTEMA"))
            return false;
        checkSession(claims, Long.valueOf(claims.getSubject()));
        return claims.getExpiration() != null
                && claims.get("roles") instanceof List<?> assigned
                && assigned.contains(role)
                && !assigned.contains("SISTEMA");
    }

    public boolean renewSessionActivity(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        Long user = Long.valueOf(claims.getSubject());
        if (user <= 0
                || claims.getExpiration() == null
                || !validSid(claims.get("sid", String.class))
                || !(claims.get("roles") instanceof List<?> assigned)
                || assigned.contains("SISTEMA")) throw inactive();
        return sessions != null && sessions.activity(user, claims.get("sid", String.class));
    }

    private void checkSession(Claims claims, Long user) {
        if (sessions == null) return;
        if (claims.get("roles") instanceof List<?> assigned && assigned.contains("SISTEMA")) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
        }
        String sid = claims.get("sid", String.class);
        if (user <= 0
                || claims.getExpiration() == null
                || !validSid(sid)
                || !(claims.get("roles") instanceof List<?> assigned)
                || assigned.contains("SISTEMA")
                || !sid.equals(sessions.sessionId(user))) throw inactive();
    }

    private static boolean validSid(String sid) {
        return sid != null && sid.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    private static org.springframework.web.server.ResponseStatusException inactive() {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED,
                "La sesión terminó por inactividad. Inicia sesión nuevamente");
    }

    public boolean isServiceToken(String token, String issuer, String subject) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return subject.equals(claims.getSubject())
                && issuer.equals(claims.getIssuer())
                && claims.getExpiration() != null
                && claims.get("roles") instanceof List<?> assigned
                && assigned.contains("SISTEMA");
    }

    public String profileServiceToken() {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("900000001")
                .issuer("m1-identidad")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(60)))
                .claim("roles", List.of("SISTEMA"))
                .signWith(key)
                .compact();
    }
}
