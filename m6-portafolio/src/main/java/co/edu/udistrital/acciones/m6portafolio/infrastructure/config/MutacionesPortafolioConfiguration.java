package co.edu.udistrital.acciones.m6portafolio.infrastructure.config;

import co.edu.udistrital.acciones.m6portafolio.infrastructure.security.ApiProblemWriter;
import co.edu.udistrital.acciones.m6portafolio.infrastructure.security.AuthenticatedUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

@Configuration
public class MutacionesPortafolioConfiguration implements WebMvcConfigurer {

    private static final String BASE = "/api/v1/positions";
    private static final Set<String> LECTURAS = Set.of("GET", "HEAD", "OPTIONS");
    private final ApiProblemWriter problemas;

    public MutacionesPortafolioConfiguration(ApiProblemWriter problemas) {
        this.problemas = problemas;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(
                new HandlerInterceptor() {
                    @Override
                    public boolean preHandle(
                            HttpServletRequest request,
                            HttpServletResponse response,
                            Object handler)
                            throws Exception {
                        Object patron =
                                request.getAttribute(
                                        HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                        if (LECTURAS.contains(request.getMethod())
                                || !(patron instanceof String ruta)
                                || !(ruta.equals(BASE + "/updates")
                                        || ruta.equals(BASE + "/reservations")
                                        || ruta.startsWith(BASE + "/reservations/"))) {
                            return true;
                        }
                        var autenticacion = SecurityContextHolder.getContext().getAuthentication();
                        if (autenticacion == null
                                || !(autenticacion.getPrincipal()
                                        instanceof AuthenticatedUser usuario)) {
                            problemas.escribir(
                                    response,
                                    HttpStatus.UNAUTHORIZED,
                                    "Se requiere un token valido",
                                    request.getRequestURI());
                            return false;
                        }
                        if (!"m5-ordenes-ejecucion".equals(usuario.issuer())
                                || !usuario.roles().equals(Set.of("INVERSIONISTA"))) {
                            problemas.escribir(
                                    response,
                                    HttpStatus.FORBIDDEN,
                                    "La operacion debe ser coordinada por M5 en nombre del"
                                        + " propietario",
                                    request.getRequestURI());
                            return false;
                        }
                        return true;
                    }
                });
    }
}
