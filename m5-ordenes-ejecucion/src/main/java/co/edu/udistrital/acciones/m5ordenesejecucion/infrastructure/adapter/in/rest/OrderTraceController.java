package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid.PublicOrderIds;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@Transactional(readOnly = true)
public class OrderTraceController {
    private final JdbcTemplate sql;
    private final PublicOrderIds publicIds;

    public OrderTraceController(JdbcTemplate sql, PublicOrderIds publicIds) {
        this.sql = sql;
        this.publicIds = publicIds;
    }

    @GetMapping("/{id}/timeline")
    public ResponseEntity<List<Event>> timeline(
            @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser user) {
        long internalId = publicIds.ownedOrder(id, user.userId());
        Integer denied = access(internalId, user);
        if (denied != null) return ResponseEntity.status(denied).build();
        return ResponseEntity.ok(
                sql.query(
                        """
                        select public_id,estado_orden,tipo_actor,causa,ocurrido_en
                        from historial_estado_orden where orden_id=? order by ocurrido_en,id
                        """,
                        (row, index) ->
                                new Event(
                                        row.getObject(1, UUID.class),
                                        row.getString(2),
                                        row.getString(3),
                                        PublicOrderIds.publicText(row.getString(4)),
                                        row.getTimestamp(5).toInstant()),
                        internalId));
    }

    @GetMapping("/{id}/costs")
    public ResponseEntity<Costs> costs(
            @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser user) {
        long internalId = publicIds.ownedOrder(id, user.userId());
        Integer denied = access(internalId, user);
        if (denied != null) return ResponseEntity.status(denied).build();
        var estimate =
                sql.queryForMap(
                        """
select o.cantidad,o.precio_estimado,o.lado_orden,c.porcentaje
from orden o join configuracion_comision c on c.id=o.configuracion_comision_id where o.id=?
""",
                        internalId);
        BigDecimal rate = (BigDecimal) estimate.get("porcentaje");
        BigDecimal gross =
                ((BigDecimal) estimate.get("precio_estimado"))
                        .multiply(
                                BigDecimal.valueOf(((Number) estimate.get("cantidad")).longValue()))
                        .setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = gross.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        boolean buy = "COMPRA".equals(estimate.get("lado_orden"));
        var executed =
                sql.queryForMap(
                        """
                        select coalesce(sum(cantidad),0) as executed_quantity,coalesce(sum(round(cantidad*precio_ejecucion,2)),0) as gross,
                        coalesce(sum(comision),0) as fee from ejecucion_orden where orden_id=?
                        """,
                        internalId);
        BigDecimal executedGross =
                ((BigDecimal) executed.get("gross")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal executedFee =
                ((BigDecimal) executed.get("fee")).setScale(2, RoundingMode.HALF_UP);
        return ResponseEntity.ok(
                new Costs(
                        rate,
                        "USD",
                        gross,
                        fee,
                        buy ? gross.add(fee) : gross.subtract(fee),
                        executedGross,
                        executedFee,
                        buy
                                ? executedGross.add(executedFee)
                                : executedGross.subtract(executedFee),
                        ((Number) estimate.get("cantidad")).intValue(),
                        ((Number) executed.get("executed_quantity")).intValue()));
    }

    private Integer access(Long id, AuthenticatedUser user) {
        if (user == null || user.esSistema()) return 403;
        var owners = sql.queryForList("select usuario_id from orden where id=?", Long.class, id);
        if (owners.isEmpty()) return 404;
        return owners.getFirst().equals(user.userId()) || user.esAdministrador() ? null : 403;
    }

    public record Event(
            UUID id,
            String state,
            String actorType,
            String cause,
            Instant occurredAt) {}

    public record Costs(
            BigDecimal rate,
            String currency,
            BigDecimal estimatedGross,
            BigDecimal estimatedCommission,
            BigDecimal estimatedTotal,
            BigDecimal executedGross,
            BigDecimal executedCommission,
            BigDecimal executedTotal, int requestedQuantity, int executedQuantity) {}
}
