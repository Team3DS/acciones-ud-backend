package co.edu.udistrital.acciones.gateway;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class SessionAuthorizationFilter implements GlobalFilter,Ordered {
    private static final Map<String,String> SERVICES=Map.ofEntries(
        Map.entry("m1-identidad","900000001"),Map.entry("m2-cuentas-fondos","900000002"),
        Map.entry("m3-catalogo-mercados","900000003"),Map.entry("m4-datos-mercado","900000004"),
        Map.entry("m5-ordenes-ejecucion","900000005"),Map.entry("m6-portafolio","900000006"),
        Map.entry("m8-notificaciones","900000008"),Map.entry("m9-perfil","900000009"),
        Map.entry("m10-suscripciones-pagos","900000010"),Map.entry("m11-reportes","900000011"),
        Map.entry("m13-administracion","900000013"));
    private final SecretKey key;
    private final ReactiveStringRedisTemplate redis;

    public SessionAuthorizationFilter(@Value("${app.jwt-secret}") String secret,ReactiveStringRedisTemplate redis){
        this.key=Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));this.redis=redis;
    }

    @Override public int getOrder(){return -100;}

    @Override public Mono<Void> filter(ServerWebExchange exchange,GatewayFilterChain chain){
        ServerWebExchange sanitized=exchange.mutate().request(request->request.headers(headers->{
            headers.remove("X-User-Id");headers.remove("X-User-Roles");
        })).build();
        return authorize(sanitized,chain);
    }

    private Mono<Void> authorize(ServerWebExchange exchange,GatewayFilterChain chain){
        String authorization=exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if(authorization==null)return chain.filter(exchange);
        if(!authorization.startsWith("Bearer ") || authorization.length()<=7)return reject(exchange,HttpStatus.UNAUTHORIZED,"TOKEN_INVALIDO");
        Claims claims;
        try{
            claims=Jwts.parser().verifyWith(key).build().parseSignedClaims(authorization.substring(7)).getPayload();
            if(claims.getExpiration()==null || claims.getSubject()==null || !claims.getSubject().matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(claims.getSubject())<1 || !(claims.get("roles") instanceof Collection<?> roles)
                    || roles.isEmpty() || roles.size()>32)throw new JwtException("Token inválido.");
        }catch(JwtException|IllegalArgumentException ex){return reject(exchange,HttpStatus.UNAUTHORIZED,"TOKEN_INVALIDO");}
        Collection<?> roles=(Collection<?>)claims.get("roles");
        for(Object role:roles)if(!(role instanceof String name) || !name.matches("(?:ROLE_)?[A-Z][A-Z0-9_]{0,63}"))return reject(exchange,HttpStatus.UNAUTHORIZED,"TOKEN_INVALIDO");
        if(roles.contains("SISTEMA") || roles.contains("ROLE_SISTEMA")){
            if(roles.size()!=1 || claims.getIssuer()==null || !claims.getSubject().equals(SERVICES.get(claims.getIssuer())))return reject(exchange,HttpStatus.FORBIDDEN,"SERVICIO_NO_AUTORIZADO");
            return chain.filter(exchange);
        }
        Object rawSid=claims.get("sid");
        if(!(rawSid instanceof String sid))return reject(exchange,HttpStatus.UNAUTHORIZED,"SESION_VENCIDA");
        try{if(!UUID.fromString(sid).toString().equals(sid))return reject(exchange,HttpStatus.UNAUTHORIZED,"SESION_VENCIDA");}
        catch(IllegalArgumentException ex){return reject(exchange,HttpStatus.UNAUTHORIZED,"SESION_VENCIDA");}
        return redis.opsForValue().get("session:{"+claims.getSubject()+"}:sid")
            .map(current->sid.equals(current)?SessionState.VALID:SessionState.INVALID)
            .defaultIfEmpty(SessionState.INVALID).onErrorReturn(SessionState.UNAVAILABLE)
            .flatMap(state->switch(state){
                case VALID->ManagementAccessPolicy.isManagement(roles)
                        && !ManagementAccessPolicy.allows(exchange.getRequest().getMethod(),exchange.getRequest().getURI())
                        ? reject(exchange,HttpStatus.FORBIDDEN,"FUNCION_EXCLUSIVA_INVERSIONISTA") : chain.filter(exchange);
                case INVALID->reject(exchange,HttpStatus.UNAUTHORIZED,"SESION_VENCIDA");
                case UNAVAILABLE->reject(exchange,HttpStatus.SERVICE_UNAVAILABLE,"SESION_NO_DISPONIBLE");
            });
    }

    private Mono<Void> reject(ServerWebExchange exchange,HttpStatus status,String code){
        var response=exchange.getResponse();response.setStatusCode(status);response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().setCacheControl("no-store");
        if(status==HttpStatus.UNAUTHORIZED)response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,"Bearer");
        byte[] body=("{\"status\":"+status.value()+",\"title\":\"Solicitud de sesión rechazada\",\"code\":\""+code+"\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
    private enum SessionState{VALID,INVALID,UNAVAILABLE}
}
