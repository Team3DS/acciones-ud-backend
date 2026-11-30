package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.JwtProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/internal/reporting")
public class ReportingController {
    private final JdbcTemplate jdbc;
    private final JwtProperties jwt;

    public ReportingController(JdbcTemplate jdbc, JwtProperties jwt) {
        this.jdbc = jdbc;
        this.jwt = jwt;
    }

    @GetMapping("/transactions")
    @Transactional(readOnly = true)
    public ExecutionPage transactions(
            @RequestParam(required = false) Long userId,
            @RequestParam Instant from,
            @RequestParam Instant to,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(required = false) Long throughId,
            @RequestParam(defaultValue = "500") int size,
            @RequestHeader("Authorization") String authorization,
            @AuthenticationPrincipal AuthenticatedUser caller) {
        requireReportsService(authorization);
        if (!from.isBefore(to)
                || afterId < 0
                || size < 1
                || size > 1000
                || userId != null && userId < 1)
            throw new IllegalArgumentException("Periodo o paginación inválidos.");
        Long maximum =
                throughId == null
                        ? jdbc.queryForObject(
                                "SELECT COALESCE(MAX(id),0) FROM ejecucion_orden", Long.class)
                        : throughId;
        if (maximum == null || maximum < 0)
            throw new IllegalArgumentException("Corte de paginación inválido.");
        String sql =
                """
SELECT e.id,e.orden_id,o.usuario_id,o.ticker,o.lado_orden,e.cantidad,e.precio_ejecucion,
e.comision,e.ejecutada_en,c.mercado_codigo,p.precio_promedio_costo,e.public_id AS execution_public_id,o.public_id AS order_public_id
FROM ejecucion_orden e JOIN orden o ON o.id=e.orden_id
JOIN configuracion_comision c ON c.id=o.configuracion_comision_id
LEFT JOIN confirmacion_ejecucion p ON p.ejecucion_orden_id=e.id AND p.servicio_participante='PORTAFOLIO'
WHERE e.ejecutada_en>=? AND e.ejecutada_en<? AND e.id>? AND e.id<=?
""";
        List<Object> args =
                new ArrayList<>(
                        List.of(Timestamp.from(from), Timestamp.from(to), afterId, maximum));
        if (userId != null) {
            sql += " AND o.usuario_id=?";
            args.add(userId);
        }
        sql += " ORDER BY e.id LIMIT ?";
        args.add(size + 1);
        List<ExecutionRow> rows =
                jdbc.query(
                        sql,
                        (rs, index) -> {
                            BigDecimal price = rs.getBigDecimal("precio_ejecucion");
                            int quantity = rs.getInt("cantidad");
                            BigDecimal gross =
                                    price.multiply(BigDecimal.valueOf(quantity))
                                            .setScale(2, RoundingMode.HALF_UP);
                            BigDecimal commission = rs.getBigDecimal("comision");
                            boolean purchase = "COMPRA".equals(rs.getString("lado_orden"));
                            BigDecimal cost = rs.getBigDecimal("precio_promedio_costo");
                            BigDecimal realized =
                                    purchase
                                            ? BigDecimal.ZERO.setScale(2)
                                            : cost == null
                                                    ? null
                                                    : price.subtract(cost)
                                                            .multiply(BigDecimal.valueOf(quantity))
                                                            .setScale(2, RoundingMode.HALF_UP);
                            return new ExecutionRow(
                                    rs.getLong("id"),
                                    rs.getLong("orden_id"),
                                    rs.getLong("usuario_id"),
                                    rs.getString("ticker"),
                                    rs.getString("lado_orden"),
                                    quantity,
                                    price,
                                    gross,
                                    commission,
                                    purchase ? gross.add(commission) : gross.subtract(commission),
                                    rs.getTimestamp("ejecutada_en").toInstant(),
                                    rs.getString("mercado_codigo"),
                                    realized, rs.getObject("execution_public_id", UUID.class), rs.getObject("order_public_id", UUID.class));
                        },
                        args.toArray());
        boolean more = rows.size() > size;
        List<ExecutionRow> content = List.copyOf(rows.subList(0, Math.min(size, rows.size())));
        return new ExecutionPage(
                content,
                content.isEmpty() ? afterId : content.getLast().executionId(),
                maximum,
                more);
    }

    private void requireReportsService(String header) {
        if (!header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Claims claims =
                Jwts.parser()
                        .verifyWith(
                                Keys.hmacShaKeyFor(jwt.secret().getBytes(StandardCharsets.UTF_8)))
                        .build()
                        .parseSignedClaims(header.substring(7))
                        .getPayload();
        if (!"900000011".equals(claims.getSubject())
                || !"m11-reportes".equals(claims.getIssuer())
                || claims.getExpiration() == null
                || !(claims.get("roles") instanceof Collection<?> roles)
                || !roles.contains("SISTEMA")
                || roles.size() != 1)
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Servicio no autorizado para reportes.");
    }

    public record ExecutionRow(
            long executionId,
            long orderId,
            long userId,
            String symbol,
            String side,
            int quantity,
            BigDecimal price,
            BigDecimal gross,
            BigDecimal commission,
            BigDecimal net,
            Instant executedAt,
            String market,
            BigDecimal realizedGross, UUID executionPublicId, UUID orderPublicId) {}

    public record ExecutionPage(
            List<ExecutionRow> content, long nextAfterId, long snapshotId, boolean hasMore) {}
}
