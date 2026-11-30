package co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.adapter.out.rest;

import co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.ProteccionReservaPort;
import co.edu.udistrital.acciones.m2cuentasfondos.domain.Reserva;
import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.security.JwtProperties;
import com.fasterxml.jackson.databind.JsonNode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

@Component
public class ProteccionReservaClient implements ProteccionReservaPort {
  private final JdbcTemplate jdbc;
  private final RestClient client;
  private final JwtProperties jwt;
  private final Clock clock;

  public ProteccionReservaClient(
      JdbcTemplate jdbc,
      JwtProperties jwt,
      Clock clock,
      @Value("${app.m5-base-url:${M5_BASE_URL:http://m5-ordenes-ejecucion:8085}}") String url) {
    this.jdbc = jdbc;
    this.jwt = jwt;
    this.clock = clock;
    var factory =
        new JdkClientHttpRequestFactory(
            java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
  }

  @Override
  public boolean permiteExpirar(Reserva reserva) {
    var rows =
        jdbc.queryForList(
            "SELECT order_id,user_id,client_order_id FROM reserva_protegida WHERE reserva_id=?",
            reserva.getId());
    if (rows.isEmpty()) return true;
    var data = rows.getFirst();
    try {
      Instant now = clock.instant();
      String token =
          Jwts.builder()
              .subject("900000002")
              .issuer("m2-cuentas-fondos")
              .claim("roles", List.of("SISTEMA"))
              .issuedAt(Date.from(now))
              .expiration(Date.from(now.plusSeconds(60)))
              .signWith(Keys.hmacShaKeyFor(jwt.getSecret().getBytes(StandardCharsets.UTF_8)))
              .compact();
      JsonNode result =
          client
              .get()
              .uri(
                  builder ->
                      builder
                          .path("/internal/orders/{id}/reservation-status")
                          .queryParam("userId", data.get("user_id"))
                          .queryParam("clientOrderId", data.get("client_order_id"))
                          .build(data.get("order_id")))
              .headers(headers -> headers.setBearerAuth(token))
              .retrieve()
              .body(JsonNode.class);
      return result != null
          && result.path("userId").isIntegralNumber()
          && result.get("userId").canConvertToLong()
          && result.get("userId").longValue() == ((Number) data.get("user_id")).longValue()
          && data.get("order_id").toString().equals(result.path("orderId").asText())
          && data.get("client_order_id").toString().equals(result.path("clientOrderId").asText())
          && Set.of("CANCELADA", "RECHAZADA", "EXPIRADA", "ORPHAN_ABSENT")
              .contains(result.path("status").asText())
          && result.path("hasFills").isBoolean()
          && !result.get("hasFills").booleanValue()
          && result.path("releaseAllowed").isBoolean()
          && result.get("releaseAllowed").booleanValue();
    } catch (RestClientException | IllegalArgumentException unavailable) {
      return false;
    }
  }
}
