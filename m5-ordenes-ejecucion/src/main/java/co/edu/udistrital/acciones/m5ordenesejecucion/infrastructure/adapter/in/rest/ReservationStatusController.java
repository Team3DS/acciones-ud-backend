package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.JwtProperties;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ReservationStatusController {
  private final OrdenRepositoryPort orders;
  private final EjecucionOrdenRepositoryPort fills;
  private final AlpacaOrderPort broker;
  private final JwtProperties jwt;

  public ReservationStatusController(
      OrdenRepositoryPort orders,
      EjecucionOrdenRepositoryPort fills,
      AlpacaOrderPort broker,
      JwtProperties jwt) {
    this.orders = orders;
    this.fills = fills;
    this.broker = broker;
    this.jwt = jwt;
  }

  @GetMapping("/internal/orders/{id}/reservation-status")
  public Status status(
      @PathVariable long id,
      @RequestParam long userId,
      @RequestParam UUID clientOrderId,
      @RequestHeader("Authorization") String authorization) {
    requireM2(authorization);
    if (id < 1 || userId < 1) throw new IllegalArgumentException("Identidad inválida");
    var found = orders.findById(id);
    if (found.isEmpty()) {
      boolean absent = broker.confirmarAusencia(clientOrderId);
      if (!absent)
        throw new ResponseStatusException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "No es posible descartar una orden pendiente del broker.");
      return new Status(Long.toString(id), userId, clientOrderId, "ORPHAN_ABSENT", false, true);
    }
    var order = found.get();
    if (order.getUsuarioId() != userId || !clientOrderId.equals(order.getClientOrderId()))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    boolean hasFills = !fills.findByOrdenId(id).isEmpty();
    boolean ended =
        Set.of("CANCELADA", "RECHAZADA", "EXPIRADA").contains(order.getEstadoOrden().name());
    return new Status(
        Long.toString(id),
        userId,
        clientOrderId,
        order.getEstadoOrden().name(),
        hasFills,
        ended && !hasFills);
  }

  private void requireM2(String header) {
    try {
      if (!header.startsWith("Bearer ")) throw new JwtException("Token requerido");
      Claims c =
          Jwts.parser()
              .verifyWith(Keys.hmacShaKeyFor(jwt.secret().getBytes(StandardCharsets.UTF_8)))
              .build()
              .parseSignedClaims(header.substring(7))
              .getPayload();
      if (!"900000002".equals(c.getSubject())
          || !"m2-cuentas-fondos".equals(c.getIssuer())
          || c.getExpiration() == null
          || !(c.get("roles") instanceof Collection<?> roles)
          || roles.size() != 1
          || !roles.contains("SISTEMA")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    } catch (JwtException | IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
  }

  public record Status(
      String orderId,
      long userId,
      UUID clientOrderId,
      String status,
      boolean hasFills,
      boolean releaseAllowed) {}
}
