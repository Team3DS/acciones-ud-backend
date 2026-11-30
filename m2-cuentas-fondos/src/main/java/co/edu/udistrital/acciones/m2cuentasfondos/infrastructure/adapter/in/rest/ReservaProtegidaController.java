package co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.*;
import co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.ReservarFondosUseCase;
import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.security.JwtProperties;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@io.swagger.v3.oas.annotations.Hidden
@RestController
@RequestMapping("/internal/order-reservations")
public class ReservaProtegidaController {
  private final ReservarFondosUseCase reserve;
  private final JdbcTemplate jdbc;
  private final JwtProperties jwt;

  public ReservaProtegidaController(
      ReservarFondosUseCase reserve, JdbcTemplate jdbc, JwtProperties jwt) {
    this.reserve = reserve;
    this.jdbc = jdbc;
    this.jwt = jwt;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Transactional
  public ReservaResponse create(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody ProtectedRequest request) {
    requireM5(authorization);
    ReservaResponse result =
        reserve.ejecutar(
            new ReservaRequest(
                request.orderId(), request.userId(), request.amount(), request.idempotencyKey()),
            request.idempotencyKey(),
            new Actor(request.userId(), false));
    if (!"PENDING".equals(result.status())
        || result.amount().compareTo(request.amount()) != 0
        || jdbc.queryForObject(
                    "SELECT monto_consumido FROM reserva WHERE id=?",
                    BigDecimal.class,
                    result.reservationId())
                .signum()
            != 0)
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "La reserva anterior ya no está disponible.");
    jdbc.update(
        "INSERT INTO reserva_protegida(reserva_id,order_id,user_id,client_order_id) VALUES(?,?,?,?)"
            + " ON CONFLICT(reserva_id) DO NOTHING",
        result.reservationId(),
        request.orderId(),
        request.userId(),
        request.clientOrderId());
    var stored =
        jdbc.queryForMap(
            "SELECT order_id,user_id,client_order_id FROM reserva_protegida WHERE reserva_id=?",
            result.reservationId());
    if (!request.orderId().equals(stored.get("order_id"))
        || request.userId().longValue() != ((Number) stored.get("user_id")).longValue()
        || !request.clientOrderId().equals(stored.get("client_order_id")))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "La reserva ya pertenece a otra orden.");
    return result;
  }

  @GetMapping("/{id}")
  public Map<String, Object> snapshot(
      @PathVariable long id, @RequestHeader("Authorization") String authorization) {
    requireM5(authorization);
    var rows =
        jdbc.queryForList(
            "SELECT r.id AS \"reservationId\",p.order_id AS \"orderId\",p.user_id AS"
                + " \"userId\",p.client_order_id AS \"clientOrderId\",r.monto AS"
                + " amount,r.monto_consumido AS consumed,CASE WHEN r.estado='PENDING' THEN"
                + " r.monto-r.monto_consumido ELSE 0 END AS \"pendingAmount\",r.estado AS status"
                + " FROM reserva r JOIN reserva_protegida p ON p.reserva_id=r.id WHERE r.id=?",
            id);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return rows.getFirst();
  }

  private void requireM5(String header) {
    try {
      if (!header.startsWith("Bearer ")) throw new JwtException("Token requerido");
      Claims claims =
          Jwts.parser()
              .verifyWith(Keys.hmacShaKeyFor(jwt.getSecret().getBytes(StandardCharsets.UTF_8)))
              .build()
              .parseSignedClaims(header.substring(7))
              .getPayload();
      if (!"900000005".equals(claims.getSubject())
          || !"m5-ordenes-ejecucion".equals(claims.getIssuer())
          || claims.getExpiration() == null
          || !(claims.get("roles") instanceof Collection<?> roles)
          || roles.size() != 1
          || !roles.contains("SISTEMA")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    } catch (JwtException | IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
  }

  public record ProtectedRequest(
      @NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String orderId,
      @NotNull @Positive Long userId,
      @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
      @NotBlank @Size(max = 64) String idempotencyKey,
      @NotNull UUID clientOrderId) {}
}
