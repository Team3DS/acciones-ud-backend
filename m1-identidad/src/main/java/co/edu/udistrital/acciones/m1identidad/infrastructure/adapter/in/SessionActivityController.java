package co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.in;

import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class SessionActivityController {
    private final JwtService jwt;

    public SessionActivityController(JwtService jwt) {
        this.jwt = jwt;
    }

    @PostMapping("/api/v1/auth/session/activity")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activity(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        try {
            if (!jwt.renewSessionActivity(authorization.substring(7)))
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "La sesión ya no está activa");
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "La sesión ya no está activa");
        } catch (org.springframework.dao.DataAccessException unavailable) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "No pudimos comprobar la sesión");
        }
    }
}
