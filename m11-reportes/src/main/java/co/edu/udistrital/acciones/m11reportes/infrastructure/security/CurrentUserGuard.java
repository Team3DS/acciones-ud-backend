package co.edu.udistrital.acciones.m11reportes.infrastructure.security;

import co.edu.udistrital.acciones.m11reportes.infrastructure.http.RemoteClient;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CurrentUserGuard implements HandlerInterceptor {
    private final RemoteClient remote;
    private final String identity;
    public CurrentUserGuard(RemoteClient remote,@Value("${app.m1-base-url}") String identity){this.remote=remote;this.identity=identity;}

    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null || !(authentication.getPrincipal() instanceof Caller))denied();
        Caller caller=(Caller)authentication.getPrincipal();caller.requireUser();
        JsonNode current;
        try{current=remote.get(identity,"/api/v1/users/me",caller.token(),Map.of());}
        catch(ResponseStatusException ex){
            if(ex.getStatusCode().is4xxClientError())denied();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"No fue posible verificar la cuenta actual.");
        }
        if(current==null || !current.path("id").isIntegralNumber() || !current.get("id").canConvertToLong()
                || current.get("id").longValue()!=caller.userId() || !current.path("estadoUsuario").isTextual() || !current.path("roles").isArray())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"La identidad actual no pudo verificarse.");
        if("BLOQUEADO".equals(current.get("estadoUsuario").asText()))denied();
        if(request.getRequestURI().endsWith("/dashboard")){
            if(!"ACTIVO".equals(current.get("estadoUsuario").asText()))denied();
            boolean executive=false;
            for(JsonNode role:current.get("roles"))if(Set.of("DIRECTIVO","ADMINISTRADOR","ADMIN").contains(role.asText()))executive=true;
            if(!executive)denied();
        }
        return true;
    }
    private void denied(){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"La cuenta no tiene acceso vigente a este reporte.");}
}
