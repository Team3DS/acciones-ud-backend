package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.JwtProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;

class ReservationStatusControllerTest {
  static final String SECRET = "reservation-status-tests-at-least-thirty-two-characters";
  OrdenRepositoryPort orders;
  EjecucionOrdenRepositoryPort fills;
  AlpacaOrderPort broker;
  ReservationStatusController controller;
  UUID client;
  Orden order;

  @BeforeEach
  void setup() {
    orders = mock(OrdenRepositoryPort.class);
    fills = mock(EjecucionOrdenRepositoryPort.class);
    broker = mock(AlpacaOrderPort.class);
    controller = new ReservationStatusController(orders, fills, broker, new JwtProperties(SECRET));
    client = UUID.randomUUID();
    order = new Orden();
    order.setId(1L);
    order.setUsuarioId(7L);
    order.setClientOrderId(client);
    order.setEstadoOrden(EstadoOrden.PENDIENTE);
    when(orders.findById(1L)).thenReturn(Optional.of(order));
    when(fills.findByOrdenId(1L)).thenReturn(List.of());
  }

  @Test
  void activeOrderRetainsAndOnlyTerminalWithoutFillsAllowsRelease() {
    assertThat(
            controller
                .status(1, 7, client, token("900000002", "m2-cuentas-fondos", "SISTEMA"))
                .releaseAllowed())
        .isFalse();
    order.setEstadoOrden(EstadoOrden.EXPIRADA);
    assertThat(
            controller
                .status(1, 7, client, token("900000002", "m2-cuentas-fondos", "SISTEMA"))
                .releaseAllowed())
        .isTrue();
    when(fills.findByOrdenId(1L)).thenReturn(List.of(mock(EjecucionOrden.class)));
    assertThat(
            controller
                .status(1, 7, client, token("900000002", "m2-cuentas-fondos", "SISTEMA"))
                .releaseAllowed())
        .isFalse();
    verify(orders, never()).findByIdForUpdate(1L);
  }

  @Test
  void orphanRequiresDefinitiveBrokerAbsence() {
    when(orders.findById(1L)).thenReturn(Optional.empty());
    assertThatThrownBy(
            () ->
                controller.status(1, 7, client, token("900000002", "m2-cuentas-fondos", "SISTEMA")))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(503));
    when(broker.confirmarAusencia(client)).thenReturn(true);
    assertThat(
            controller
                .status(1, 7, client, token("900000002", "m2-cuentas-fondos", "SISTEMA"))
                .status())
        .isEqualTo("ORPHAN_ABSENT");
  }

  @Test
  void rejectsOwnerTokenAndWrongServiceIdentity() {
    for (String token :
        List.of(
            token("7", "m1-usuarios-auth", "INVERSIONISTA"),
            token("900000001", "m2-cuentas-fondos", "SISTEMA"),
            token("900000002", "m1-usuarios-auth", "SISTEMA"))) {
      assertThatThrownBy(() -> controller.status(1, 7, client, token))
          .isInstanceOf(ResponseStatusException.class)
          .satisfies(
              e ->
                  assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(403));
    }
    verifyNoInteractions(orders);
  }

  @Test
  void rejectsBindingMismatch() {
    assertThatThrownBy(
            () ->
                controller.status(1, 8, client, token("900000002", "m2-cuentas-fondos", "SISTEMA")))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(
            () ->
                controller.status(
                    1, 7, UUID.randomUUID(), token("900000002", "m2-cuentas-fondos", "SISTEMA")))
        .isInstanceOf(ResponseStatusException.class);
  }

  String token(String subject, String issuer, String role) {
    return "Bearer "
        + Jwts.builder()
            .subject(subject)
            .issuer(issuer)
            .claim("roles", List.of(role))
            .expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
  }
}
