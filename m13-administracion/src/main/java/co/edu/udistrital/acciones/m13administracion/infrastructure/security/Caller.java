package co.edu.udistrital.acciones.m13administracion.infrastructure.security;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
public record Caller(long userId, Set<String> roles, String issuer, String token) {
    public void requireUser() {
        if (roles.contains("SISTEMA")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Se requiere una sesión de usuario.");
    }
    public void requireService(String expectedIssuer, long expectedId) {
        if (userId != expectedId || !expectedIssuer.equals(issuer) || !roles.equals(Set.of("SISTEMA")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Servicio no autorizado.");
    }
}
