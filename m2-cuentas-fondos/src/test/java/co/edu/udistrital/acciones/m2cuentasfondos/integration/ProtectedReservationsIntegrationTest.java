package co.edu.udistrital.acciones.m2cuentasfondos.integration;

import static org.assertj.core.api.Assertions.*;

import co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.ExpirarReservasUseCase;
import co.edu.udistrital.acciones.m2cuentasfondos.support.TokenTestFactory;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@TestPropertySource(properties = {"app.reservas.expiracion.habilitada=false"})
class ProtectedReservationsIntegrationTest extends AbstractIntegrationTest {
  static HttpServer source;
  static volatile int code = 503;
  static volatile String body = "{}";

  static {
    try {
      source = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      source.createContext(
          "/internal/orders/",
          exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
          });
      source.start();
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @DynamicPropertySource
  static void source(DynamicPropertyRegistry registry) {
    registry.add("app.m5-base-url", () -> "http://127.0.0.1:" + source.getAddress().getPort());
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired ExpirarReservasUseCase expiry;
  @LocalServerPort int port;
  long user;
  UUID client;
  long reservation;
  String order;

  @BeforeEach
  void create() {
    code = 503;
    body = "{}";
    user = 99200 + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1000000);
    client = UUID.randomUUID();
    order = Long.toString(user);
    var h = headers(TokenTestFactory.token(1, "ADMINISTRADOR"));
    h.set("Idempotency-Key", "DEP:" + client);
    assertThat(
            rest.exchange(
                    "/api/v1/funds/deposits",
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of("userId", user, "amount", 500), h),
                    Map.class)
                .getStatusCode())
        .isEqualTo(HttpStatus.CREATED);
    var request =
        Map.of(
            "orderId",
            order,
            "userId",
            user,
            "amount",
            102,
            "idempotencyKey",
            "RES:" + client,
            "clientOrderId",
            client);
    var response =
        rest.exchange(
            "/internal/order-reservations",
            HttpMethod.POST,
            new HttpEntity<>(request, headers(system())),
            Map.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    reservation = ((Number) response.getBody().get("reservationId")).longValue();
    var repeated =
        rest.exchange(
            "/internal/order-reservations",
            HttpMethod.POST,
            new HttpEntity<>(request, headers(system())),
            Map.class);
    assertThat(repeated.getBody().get("reservationId"))
        .isEqualTo(response.getBody().get("reservationId"));
  }

  @Test
  void userCannotCreateProtectedBindings() {
    var response =
        rest.exchange(
            "/internal/order-reservations",
            HttpMethod.POST,
            new HttpEntity<>(
                Map.of(
                    "orderId",
                    order,
                    "userId",
                    user,
                    "amount",
                    1,
                    "idempotencyKey",
                    "X:" + client,
                    "clientOrderId",
                    UUID.randomUUID()),
                headers(TokenTestFactory.token(user, "INVERSIONISTA"))),
            String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
  }

  @Test
  void ownerCannotReleaseProtectedReservationIncludingNormalizedPaths() {
    for (String suffix : List.of("release", "release;x=1", "%72elease")) {
      var response =
          rest.exchange(
              URI.create(
                  "http://localhost:"
                      + port
                      + "/api/v1/funds/reservations/"
                      + reservation
                      + "/"
                      + suffix),
              HttpMethod.POST,
              new HttpEntity<>(
                  Map.of("reason", "manual"),
                  headers(TokenTestFactory.token(user, "INVERSIONISTA"))),
              String.class);
      assertThat(response.getStatusCode().is4xxClientError()).as(suffix).isTrue();
      assertState("PENDING");
    }
  }

  @Test
  void coordinatorCanReleaseIdempotently() {
    var h = headers(delegated());
    for (int i = 0; i < 2; i++) {
      var response =
          rest.exchange(
              "/api/v1/funds/reservations/" + reservation + "/release",
              HttpMethod.POST,
              new HttpEntity<>(Map.of("reason", "Orden cancelada"), h),
              Map.class);
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
    assertState("RELEASED");
    assertThat(
            jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta WHERE user_id=?",
                java.math.BigDecimal.class,
                user))
        .isEqualByComparingTo("500");
  }

  @Test
  void m5OutageAndActiveGtcRetainExpiredTtlAndOnlyTerminalProofReleases() {
    age();
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("PENDING");
    code = 200;
    body = status(false, false);
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("PENDING");
    body = status(true, true);
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("PENDING");
    body = status(false, true);
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("EXPIRED");
  }

  @Test
  void malformedOwnershipOrFractionalUserIdCannotRelease() {
    age();
    code = 200;
    body = status(false, true).replace("\"userId\":" + user, "\"userId\":" + user + ".5");
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("PENDING");
    body = status(false, true).replace(client.toString(), UUID.randomUUID().toString());
    expiry.ejecutar();
    expiry.ejecutar();
    assertState("PENDING");
  }

  @Test
  void releasedReservationCannotBeReusedAsNewProtectedHold() {
    rest.exchange(
        "/api/v1/funds/reservations/" + reservation + "/release",
        HttpMethod.POST,
        new HttpEntity<>(Map.of("reason", "cancel"), headers(delegated())),
        Map.class);
    var response =
        rest.exchange(
            "/internal/order-reservations",
            HttpMethod.POST,
            new HttpEntity<>(
                Map.of(
                    "orderId",
                    order,
                    "userId",
                    user,
                    "amount",
                    102,
                    "idempotencyKey",
                    "RES:" + client,
                    "clientOrderId",
                    client),
                headers(system())),
            String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertState("RELEASED");
  }

  @Autowired
  co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.LiberarReservaUseCase
      internalRelease;

  @Autowired
  co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.ConfirmarReservaUseCase
      internalConfirm;

  @Test
  void trustedInternalEventCanReleaseProtectedReservationWithoutHttpContext() {
    internalConfirm.ejecutar(
        reservation,
        new co.edu.udistrital.acciones.m2cuentasfondos.application.dto.ConfirmarReservaRequest(
            "fill:" + client, java.math.BigDecimal.TEN, false),
        co.edu.udistrital.acciones.m2cuentasfondos.application.dto.Actor.sistema());
    internalRelease.ejecutar(
        reservation,
        new co.edu.udistrital.acciones.m2cuentasfondos.application.dto.LiberarReservaRequest(
            "Orden cancelada confirmada por evento"),
        co.edu.udistrital.acciones.m2cuentasfondos.application.dto.Actor.sistema());
    assertState("RELEASED");
  }

  void age() {
    jdbc.update(
        "UPDATE reserva SET creado_en=CURRENT_TIMESTAMP-INTERVAL '2 days' WHERE id=?", reservation);
  }

  void assertState(String state) {
    assertThat(
            jdbc.queryForObject("SELECT estado FROM reserva WHERE id=?", String.class, reservation))
        .isEqualTo(state);
  }

  String status(boolean fills, boolean release) {
    return "{\"orderId\":\""
        + order
        + "\",\"userId\":"
        + user
        + ",\"clientOrderId\":\""
        + client
        + "\",\"status\":\"RECHAZADA\",\"hasFills\":"
        + fills
        + ",\"releaseAllowed\":"
        + release
        + "}";
  }

  String system() {
    return token("900000005", "SISTEMA");
  }

  String delegated() {
    return token("" + user, "INVERSIONISTA");
  }

  String token(String subject, String role) {
    return Jwts.builder()
        .subject(subject)
        .issuer("m5-ordenes-ejecucion")
        .claim("roles", List.of(role))
        .expiration(Date.from(Instant.now().plusSeconds(60)))
        .signWith(Keys.hmacShaKeyFor(TokenTestFactory.SECRETO.getBytes(StandardCharsets.UTF_8)))
        .compact();
  }

  HttpHeaders headers(String token) {
    var h = new HttpHeaders();
    h.setContentType(MediaType.APPLICATION_JSON);
    h.setBearerAuth(token);
    return h;
  }
}
