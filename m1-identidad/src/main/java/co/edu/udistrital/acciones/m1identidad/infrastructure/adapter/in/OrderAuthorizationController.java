package co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.in;

import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.OrderAuthorizationService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/internal/order-authorizations/{userId}")
public class OrderAuthorizationController {
    private final OrderAuthorizationService service;
    private final JwtService jwt;

    public OrderAuthorizationController(OrderAuthorizationService service, JwtService jwt) {
        this.service = service;
        this.jwt = jwt;
    }

    @PostMapping("/challenge")
    public OrderAuthorizationService.Challenge challenge(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable long userId,
            @Valid @RequestBody ChallengeRequest request) {
        authorize(authorization);
        return service.challenge(userId, request.orderDigest());
    }

    @PostMapping("/consume")
    public Map<String, Boolean> consume(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable long userId,
            @Valid @RequestBody ConsumeRequest request) {
        authorize(authorization);
        return Map.of(
                "accepted",
                service.consume(
                        userId, request.challengeId(), request.orderDigest(), request.code()));
    }

    private void authorize(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        try {
            if (!jwt.isServiceToken(
                    authorization.substring(7), "m5-ordenes-ejecucion", "900000005")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> unavailable() {
        return org.springframework.http.ResponseEntity.status(503)
                .body(Map.of("message", "Autorización temporalmente no disponible"));
    }

    public record ChallengeRequest(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String orderDigest) {}

    public record ConsumeRequest(
            @NotNull UUID challengeId,
            @NotNull @Pattern(regexp = "[0-9a-f]{64}") String orderDigest,
            @NotNull @Pattern(regexp = "[0-9]{6}") String code) {
        @Override
        public String toString() {
            return "ConsumeRequest[contenido protegido]";
        }
    }
}
