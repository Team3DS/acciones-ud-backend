package co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.in;

import co.edu.udistrital.acciones.m1identidad.application.dto.ChangePasswordRequest;
import co.edu.udistrital.acciones.m1identidad.application.dto.UpdateUserRequest;
import co.edu.udistrital.acciones.m1identidad.application.dto.UserInfoResponse;
import co.edu.udistrital.acciones.m1identidad.application.service.UserApplicationService;
import co.edu.udistrital.acciones.m1identidad.application.service.UserManagementService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.Map;

@RestController
public class AccountManagementController {
    private final UserManagementService management;
    private final UserApplicationService users;
    private final JwtService jwt;

    public AccountManagementController(UserManagementService management, UserApplicationService users, JwtService jwt) {
        this.management = management;
        this.users = users;
        this.jwt = jwt;
    }

    @PutMapping("/api/v1/users/me")
    public UserInfoResponse update(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody UpdateUserRequest request) {
        Long id = human(authorization);
        management.update(id, request);
        return users.getUserProfile(id);
    }

    @PostMapping("/api/v1/users/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void password(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody ChangePasswordRequest request) {
        management.password(human(authorization), request);
    }

    @GetMapping("/internal/admin/users")
    public Map<String, Object> list(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "") String query) {
        administrator(authorization);
        return management.list(page, size, query);
    }

    @PatchMapping("/internal/admin/users/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void status(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long id, @Valid @RequestBody StatusRequest request) {
        management.status(id, administrator(authorization), request.estado(), request.motivo());
    }

    @GetMapping("/internal/users/{id}/trading-status")
    public Map<String, Object> trading(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long id) {
        service(authorization, "m5-ordenes-ejecucion", "900000005");
        return management.tradingStatus(id);
    }

    @GetMapping("/internal/reporting/users")
    public Map<String, Object> statistics(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(required = false) OffsetDateTime from, @RequestParam(required = false) OffsetDateTime to) {
        service(authorization, "m11-reportes", "900000011");
        return management.statistics(from, to);
    }

    @GetMapping("/internal/users/monthly-report-subscribers")
    public Map<String, Object> subscribers(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        service(authorization, "m8-notificaciones", "900000008");
        return management.monthlySubscribers(page, size);
    }

    private Long administrator(String authorization) {
        Long id = user(authorization, "ADMINISTRADOR");
        if (!Boolean.TRUE.equals(management.tradingStatus(id).get("tradingAllowed"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return id;
    }

    private Long user(String authorization, String role) {
        String token = bearer(authorization);
        try {
            Long id = jwt.parseUserId(token);
            if (id <= 0 || !jwt.hasRole(token, role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            return id;
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    private Long human(String authorization) {
        try {
            Long id = jwt.parseUserId(bearer(authorization));
            if (id <= 0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            return id;
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    private void service(String authorization, String issuer, String subject) {
        try {
            if (!jwt.isServiceToken(bearer(authorization), issuer, subject)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    private String bearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return authorization.substring(7);
    }

    public record StatusRequest(@NotBlank String estado, @NotBlank @Size(max = 500) String motivo) {}
}
