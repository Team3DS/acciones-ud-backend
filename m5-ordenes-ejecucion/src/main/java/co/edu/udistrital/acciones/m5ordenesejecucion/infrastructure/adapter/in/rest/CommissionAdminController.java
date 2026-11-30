package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/internal/admin/commissions")
public class CommissionAdminController {
    private final JdbcTemplate jdbc;

    public CommissionAdminController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AuthenticatedUser caller) {
        requireAdmin(caller);
        return jdbc.queryForList(
                """
SELECT id,mercado_codigo AS "mercadoCodigo",porcentaje,vigente_desde AS "vigenteDesde",
vigente_hasta AS "vigenteHasta",motivo,creado_por_usuario_id AS "creadoPorUsuarioId",creado_en AS "creadoEn"
FROM configuracion_comision WHERE vigente_desde<=CURRENT_TIMESTAMP AND
(vigente_hasta IS NULL OR vigente_hasta>CURRENT_TIMESTAMP) ORDER BY mercado_codigo
""");
    }

    @PutMapping("/{market}")
    @Transactional
    public Map<String, Object> update(
            @PathVariable String market,
            @Valid @RequestBody Change request,
            @RequestHeader("Idempotency-Key") String key,
            @AuthenticationPrincipal AuthenticatedUser caller) {
        requireAdmin(caller);
        String code = market.toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_]{1,30}") || key.length() > 128 || key.isBlank())
            throw new IllegalArgumentException("Código o clave inválidos.");
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", "commission-command:" + key);
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", "commission:" + code);
        List<Map<String, Object>> oldRequest =
                jdbc.queryForList(
                        "SELECT * FROM commission_admin_request WHERE idempotency_key=?", key);
        if (!oldRequest.isEmpty()) {
            Map<String, Object> existing = oldRequest.getFirst();
            if (((Number) existing.get("actor_user_id")).longValue() != caller.userId()
                    || !code.equals(existing.get("market"))
                    || request.rate().compareTo((BigDecimal) existing.get("rate")) != 0
                    || !request.reason().equals(existing.get("reason")))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "La clave ya pertenece a otro cambio.");
            return result(((Number) existing.get("commission_id")).longValue());
        }
        List<Long> active =
                jdbc.query(
                        "SELECT id FROM configuracion_comision WHERE mercado_codigo=? AND"
                            + " vigente_desde<=CURRENT_TIMESTAMP AND (vigente_hasta IS NULL OR"
                            + " vigente_hasta>CURRENT_TIMESTAMP) FOR UPDATE",
                        (rs, n) -> rs.getLong(1),
                        code);
        if (active.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "El mercado no tiene una comisión configurada.");
        Instant now = Instant.now();
        jdbc.update(
                "UPDATE configuracion_comision SET vigente_hasta=? WHERE mercado_codigo=? AND"
                    + " vigente_desde<=? AND (vigente_hasta IS NULL OR vigente_hasta>?)",
                Timestamp.from(now),
                code,
                Timestamp.from(now),
                Timestamp.from(now));
        Long id =
                jdbc.queryForObject(
                        """
INSERT INTO configuracion_comision(mercado_codigo,porcentaje,vigente_desde,motivo,creado_por_usuario_id,creado_en)
VALUES(?,?,?,?,?,?) RETURNING id
""",
                        Long.class,
                        code,
                        request.rate(),
                        Timestamp.from(now),
                        request.reason(),
                        caller.userId(),
                        Timestamp.from(now));
        jdbc.update(
                "INSERT INTO"
                    + " commission_admin_request(idempotency_key,actor_user_id,market,rate,reason,commission_id,created_at)"
                    + " VALUES(?,?,?,?,?,?,?)",
                key,
                caller.userId(),
                code,
                request.rate(),
                request.reason(),
                id,
                Timestamp.from(now));
        return result(Objects.requireNonNull(id));
    }

    private Map<String, Object> result(long id) {
        return jdbc.queryForMap(
                "SELECT id,mercado_codigo AS \"mercadoCodigo\",porcentaje,vigente_desde AS"
                    + " \"vigenteDesde\",vigente_hasta AS"
                    + " \"vigenteHasta\",motivo,creado_por_usuario_id AS"
                    + " \"creadoPorUsuarioId\",creado_en AS \"creadoEn\" FROM"
                    + " configuracion_comision WHERE id=?",
                id);
    }

    private void requireAdmin(AuthenticatedUser caller) {
        if (!caller.esAdministrador() || caller.esSistema())
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Se requiere rol de administrador.");
    }

    public record Change(
            @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4)
                    BigDecimal rate,
            @NotBlank @Size(max = 500) String reason) {}
}
