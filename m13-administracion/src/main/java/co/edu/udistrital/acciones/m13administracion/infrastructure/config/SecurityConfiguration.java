package co.edu.udistrital.acciones.m13administracion.infrastructure.config;
import co.edu.udistrital.acciones.m13administracion.infrastructure.security.*;
import java.time.Clock;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
@Configuration
@EnableMethodSecurity
public class SecurityConfiguration {
    @Bean public Clock clock() { return Clock.systemUTC(); }
    @Bean public SecurityFilterChain security(HttpSecurity http, JwtTokens tokens) throws Exception {
        // JWT is accepted only from the explicit Authorization header. Cookies, Basic auth and sessions do not authenticate.
        return http.csrf(c -> c.disable()).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health", "/actuator/health/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/error").permitAll().anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint((r,s,x) -> {
                s.setStatus(401); s.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); s.getWriter().write("{\"status\":401,\"title\":\"Autenticación requerida\"}");
            }).accessDeniedHandler((r,s,x) -> {
                s.setStatus(403); s.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); s.getWriter().write("{\"status\":403,\"title\":\"Acceso denegado\"}");
            })).addFilterBefore(new JwtFilter(tokens), UsernamePasswordAuthenticationFilter.class).build();
    }
}
