package co.edu.udistrital.acciones.m3catalogomercados.infrastructure.security;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CurrentAdministratorGuard implements HandlerInterceptor {
    private final RestClient identity;

    public CurrentAdministratorGuard(@Value("${app.identity-url:http://m1-identidad:8081}") String url) {
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.identity=RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    @Override
    public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
        if(administrative(request))requireCurrentAdministrator(request);
        return true;
    }

    private void requireCurrentAdministrator(HttpServletRequest request) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null || !(authentication.getPrincipal() instanceof Long))denied();
        long userId=(Long)authentication.getPrincipal();
        String authorization=request.getHeader(HttpHeaders.AUTHORIZATION);
        if(authorization==null || !authorization.startsWith("Bearer "))denied();
        try {
            JsonNode user=identity.get().uri("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION,authorization).retrieve().body(JsonNode.class);
            if(user==null || !user.path("id").isIntegralNumber() || !user.get("id").canConvertToLong()
                    || user.get("id").longValue()!=userId || !"ACTIVO".equals(user.path("estadoUsuario").asText()) || !user.path("roles").isArray())denied();
            boolean administrator=false;
            for(JsonNode role:user.get("roles"))if("ADMINISTRADOR".equals(role.asText()) || "ADMIN".equals(role.asText()))administrator=true;
            if(!administrator)denied();
        }catch(RestClientResponseException ex){
            if(ex.getStatusCode().is4xxClientError())denied();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"No es posible verificar los permisos actuales.");
        }catch(RestClientException ex){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"No es posible verificar los permisos actuales.");}
    }

    private boolean administrative(HttpServletRequest request) {
        String path=request.getRequestURI();
        if(path.equals("/api/v1/catalog/restrictions") || path.startsWith("/api/v1/catalog/restrictions/"))return true;
        if(!java.util.Set.of("POST","PATCH","PUT","DELETE").contains(request.getMethod()))return false;
        if("POST".equals(request.getMethod()) && path.equals("/api/v1/instruments/validate"))return false;
        return path.equals("/api/v1/markets") || path.startsWith("/api/v1/markets/") || path.equals("/api/v1/catalog/markets")
            || path.startsWith("/api/v1/catalog/markets/") || path.equals("/api/v1/instruments") || path.startsWith("/api/v1/instruments/");
    }

    private void denied(){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"La cuenta no tiene administración activa.");}
}
