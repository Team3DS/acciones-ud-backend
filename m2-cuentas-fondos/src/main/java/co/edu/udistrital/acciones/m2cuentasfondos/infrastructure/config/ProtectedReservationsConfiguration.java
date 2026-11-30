package co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.config;

import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.security.JwtProperties;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class ProtectedReservationsConfiguration
    implements WebMvcConfigurer,
        co.edu.udistrital.acciones.m2cuentasfondos.application.port.out.AutorizacionReservaPort {
  private final JdbcTemplate jdbc;
  private final JwtProperties jwt;

  public ProtectedReservationsConfiguration(JdbcTemplate jdbc, JwtProperties jwt) {
    this.jdbc = jdbc;
    this.jwt = jwt;
  }

  @Override
  public void validarProtegida(long reservationId, long userId) {
    if (jdbc.queryForList(
            "SELECT reserva_id FROM reserva_protegida WHERE reserva_id=?", reservationId)
        .isEmpty()) return;
    var attributes =
        org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
    if (!(attributes
        instanceof org.springframework.web.context.request.ServletRequestAttributes web))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    requireCoordinator(web.getRequest().getHeader("Authorization"), Long.toString(userId));
  }

  private void requireCoordinator(String header, String owner) {
    try {
      if (header == null || !header.startsWith("Bearer "))
        throw new JwtException("Token requerido");
      Claims claims =
          Jwts.parser()
              .verifyWith(Keys.hmacShaKeyFor(jwt.getSecret().getBytes(StandardCharsets.UTF_8)))
              .build()
              .parseSignedClaims(header.substring(7))
              .getPayload();
      if (!"m5-ordenes-ejecucion".equals(claims.getIssuer())
          || claims.getExpiration() == null
          || !owner.equals(claims.getSubject())) throw new JwtException("Servicio no autorizado");
    } catch (JwtException | IllegalArgumentException ex) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN,
          "La reserva está vinculada a una orden; modifique la orden desde M5.");
    }
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(
            new org.springframework.web.servlet.HandlerInterceptor() {
              @Override
              public boolean preHandle(
                  jakarta.servlet.http.HttpServletRequest request,
                  jakarta.servlet.http.HttpServletResponse response,
                  Object handler) {
                Object route =
                    request.getAttribute(
                        org.springframework.web.servlet.HandlerMapping
                            .BEST_MATCHING_PATTERN_ATTRIBUTE);
                if (!"POST".equals(request.getMethod())
                    || route == null
                    || !(route.toString().endsWith("/confirm")
                        || route.toString().endsWith("/release"))) return true;
                Object variables =
                    request.getAttribute(
                        org.springframework.web.servlet.HandlerMapping
                            .URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                if (!(variables instanceof java.util.Map<?, ?> ids) || ids.get("id") == null)
                  throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                var protectedRows =
                    jdbc.queryForList(
                        "SELECT user_id FROM reserva_protegida WHERE reserva_id=?",
                        Long.parseLong(ids.get("id").toString()));
                if (protectedRows.isEmpty()) return true;
                requireCoordinator(
                    request.getHeader("Authorization"),
                    protectedRows.getFirst().get("user_id").toString());
                return true;
              }
            })
        .addPathPatterns("/api/v1/funds/reservations/**");
  }
}
