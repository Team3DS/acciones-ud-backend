package co.edu.udistrital.acciones.gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.*;
import org.springframework.http.*;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionAuthorizationFilterTest {
    private static final String SECRET="gateway-session-tests-at-least-thirty-two-bytes";
    ReactiveStringRedisTemplate redis;
    ReactiveValueOperations<String,String> values;
    SessionAuthorizationFilter filter;
    AtomicInteger forwarded;
    GatewayFilterChain chain;
    @BeforeEach @SuppressWarnings("unchecked") void setup(){
        redis=mock(ReactiveStringRedisTemplate.class);values=mock(ReactiveValueOperations.class);when(redis.opsForValue()).thenReturn(values);
        filter=new SessionAuthorizationFilter(SECRET,redis);forwarded=new AtomicInteger();chain=exchange->{forwarded.incrementAndGet();return Mono.empty();};
    }

    @Test void requestsWithoutAuthorizationKeepPublicAndWebsocketBehavior(){
        var exchange=MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/market/ws/quotes/info"));
        filter.filter(exchange,chain).block();assertThat(forwarded).hasValue(1);verifyNoInteractions(values);
    }
    @Test void untrustedIdentityHeadersAreNeverForwardedEvenWithoutBearer(){
        var exchange=MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/orders")
                .header("x-user-id","8").header("X-User-Roles","ADMINISTRADOR","INVERSIONISTA").header("X-Trace-Id","retained"));
        filter.filter(exchange,request->{
            assertThat(request.getRequest().getHeaders().getFirst("X-User-Id")).isNull();
            assertThat(request.getRequest().getHeaders().getFirst("x-user-roles")).isNull();
            assertThat(request.getRequest().getHeaders().getFirst("X-Trace-Id")).isEqualTo("retained");
            forwarded.incrementAndGet();return Mono.empty();
        }).block();
        assertThat(forwarded).hasValue(1);verifyNoInteractions(values);
    }
    @Test void validSidPassesAndDoesNotRenewOrWriteRedisTtl(){
        String sid=UUID.randomUUID().toString();when(values.get("session:{7}:sid")).thenReturn(Mono.just(sid));
        var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),sid,60,SECRET));
        filter.filter(exchange,chain).block();assertThat(forwarded).hasValue(1);assertThat(exchange.getResponse().getStatusCode()).isNull();
        verify(values).get("session:{7}:sid");verifyNoMoreInteractions(values);verify(redis).opsForValue();verifyNoMoreInteractions(redis);
    }
    @Test void expiredSignedTokenIsRejectedBeforeRedis(){
        var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),UUID.randomUUID().toString(),-1,SECRET));
        filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);assertThat(forwarded).hasValue(0);verifyNoInteractions(values);
    }
    @Test void differentSigningKeyCannotForgeSession(){
        var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),UUID.randomUUID().toString(),60,"forged-token-secret-at-least-thirty-two-bytes"));
        filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);verifyNoInteractions(values);
    }
    @Test void missingOrMalformedSidRequiresNewLogin(){
        for(String sid:Arrays.asList(null,"invalid","1-1-1-1-1")){
            var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),sid,60,SECRET));filter.filter(exchange,chain).block();
            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }verifyNoInteractions(values);
    }
    @Test void expiredOrReplacedSessionIsRejectedImmediately(){
        when(values.get("session:{7}:sid")).thenReturn(Mono.empty(),Mono.just(UUID.randomUUID().toString()));
        for(int i=0;i<2;i++){
            var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),UUID.randomUUID().toString(),60,SECRET));filter.filter(exchange,chain).block();
            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }assertThat(forwarded).hasValue(0);
    }
    @Test void redisFailureReturns503WithoutForwardingOrExposingError(){
        when(values.get("session:{7}:sid")).thenReturn(Mono.error(new IllegalStateException("private-redis-detail")));
        var exchange=exchange(token("7",null,List.of("INVERSIONISTA"),UUID.randomUUID().toString(),60,SECRET));filter.filter(exchange,chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);assertThat(forwarded).hasValue(0);
        assertThat(exchange.getResponse().getBodyAsString().block()).doesNotContain("private-redis-detail");
    }
    @Test void onlyRegisteredSystemIssuerAndSubjectBypassRedis(){
        var valid=exchange(token("900000011","m11-reportes",List.of("SISTEMA"),null,60,SECRET));filter.filter(valid,chain).block();
        assertThat(forwarded).hasValue(1);verifyNoInteractions(values);
        for(String issuer:Arrays.asList(null,"m11-reportes","unknown")){
            var invalid=exchange(token("900000005",issuer,List.of("SISTEMA"),null,60,SECRET));filter.filter(invalid,chain).block();
            assertThat(invalid.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }
    @Test void mixedSystemAndHumanRolesCannotUseExemption(){
        var exchange=exchange(token("900000011","m11-reportes",List.of("SISTEMA","ADMINISTRADOR"),null,60,SECRET));filter.filter(exchange,chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);verifyNoInteractions(values);
    }
    @Test void nonBearerAuthorizationIsRejected(){
        var exchange=MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/orders").header("Authorization","Basic ignored"));filter.filter(exchange,chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);assertThat(forwarded).hasValue(0);
    }
    @Test void managementCannotUsePersonalInvestmentEvenWithLegacyInvestorRole(){
        String sid=UUID.randomUUID().toString();when(values.get("session:{7}:sid")).thenReturn(Mono.just(sid));
        List<String> paths=List.of("/api/v1/accounts/7/balance","/api/v1/funds/deposits","/api/v1/funds/withdrawals",
                "/api/v1/orders","/api/v1/orders/1/cancel","/api/v1/executions/1","/api/v1/portfolio/7",
                "/api/v1/positions/7","/api/v1/subscriptions","/api/v1/payments/invoices","/api/v1/watchlist",
                "/api/v1/alerts/price","/api/v1/notifications/markets","/api/v1/notifications/preferences","/api/v1/profile/preferences",
                "/api/v1/reports/transactions","/api/v1/reports/pnl","/api/v1/markets","/api/v1/quotes/AAPL");
        for(String role:List.of("ADMIN","ADMINISTRADOR","DIRECTIVO","ROLE_ADMIN","ROLE_ADMINISTRADOR","ROLE_DIRECTIVO")){
            String jwt=token("7",null,List.of(role,"INVERSIONISTA"),sid,60,SECRET);
            for(String path:paths)for(HttpMethod method:List.of(HttpMethod.GET,HttpMethod.POST,HttpMethod.PUT,HttpMethod.PATCH,HttpMethod.DELETE)){
                var exchange=MockServerWebExchange.from(MockServerHttpRequest.method(method,path).header(HttpHeaders.AUTHORIZATION,"Bearer "+jwt));
                filter.filter(exchange,chain).block();
                assertThat(exchange.getResponse().getStatusCode()).as("%s %s %s",role,method,path).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(exchange.getResponse().getBodyAsString().block()).contains("FUNCION_EXCLUSIVA_INVERSIONISTA");
            }
        }
        assertThat(forwarded).hasValue(0);
    }
    @Test void managementKeepsOwnAccountNotificationsAndPlatformManagement(){
        String sid=UUID.randomUUID().toString();when(values.get("session:{7}:sid")).thenReturn(Mono.just(sid));
        Map<String,HttpMethod> paths=new LinkedHashMap<>();
        for(String path:List.of("/api/v1/users/me","/api/v1/profile","/api/v1/notifications","/api/v1/notifications/unread-count",
                "/api/v1/reports/dashboard?zone=America%2FBogota","/api/v1/directivo/dashboard",
                "/api/v1/admin/users","/api/v1/admin/commissions"))paths.put(path,HttpMethod.GET);
        paths.put("/api/v1/users/me/",HttpMethod.PUT);paths.put("/api/v1/profile/",HttpMethod.PUT);
        paths.put("/api/v1/users/me/password",HttpMethod.POST);
        paths.put("/api/v1/notifications/019ad37d-5210-7ac1-8d81-fd7b78d4b010/read",HttpMethod.PATCH);paths.put("/api/v1/admin/markets/NYSE",HttpMethod.PATCH);
        for(String role:List.of("ADMINISTRADOR","DIRECTIVO"))for(var item:paths.entrySet()){
            var exchange=MockServerWebExchange.from(MockServerHttpRequest.method(item.getValue(),item.getKey())
                    .header(HttpHeaders.AUTHORIZATION,"Bearer "+token("7",null,List.of(role),sid,60,SECRET)));
            filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).isNull();
        }
        assertThat(forwarded).hasValue(paths.size()*2);
    }
    @Test void investorKeepsInvestmentNotificationPreferences(){
        String sid=UUID.randomUUID().toString();when(values.get("session:{7}:sid")).thenReturn(Mono.just(sid));
        String jwt=token("7",null,List.of("INVERSIONISTA"),sid,60,SECRET);
        for(HttpMethod method:List.of(HttpMethod.GET,HttpMethod.PATCH)){
            var exchange=MockServerWebExchange.from(MockServerHttpRequest.method(method,"/api/v1/notifications/preferences")
                    .header(HttpHeaders.AUTHORIZATION,"Bearer "+jwt));
            filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).isNull();
        }
        assertThat(forwarded).hasValue(2);
    }
    @Test void managementAllowlistCannotBeBypassedWithAmbiguousPathsOrLookalikes(){
        String sid=UUID.randomUUID().toString();when(values.get("session:{7}:sid")).thenReturn(Mono.just(sid));
        String jwt=token("7",null,List.of("ADMINISTRADOR","INVERSIONISTA"),sid,60,SECRET);
        for(String path:List.of("/api/v1/admin/../funds/deposits","/api/v1/admin/./users","/api/v1/admin//users",
                "/api/v1/admin%2f..%2ffunds","/api/v1/admin%5c..%5cfunds","/api/v1/admin/%252e%252e/funds",
                "/api/v1/admin;x=1/users","/api/v1/%61dmin/users","/api/v1/users/mex","/api/v1/profile/preferences",
                "/api/v1/reports/dashboard/extra","/api/v1/adminx/users","/api/v1/admin/%00/users")){
            var exchange=MockServerWebExchange.from(MockServerHttpRequest.method(HttpMethod.GET,java.net.URI.create(path)).header(HttpHeaders.AUTHORIZATION,"Bearer "+jwt));
            filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
        }
        var method=MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/reports/dashboard").header(HttpHeaders.AUTHORIZATION,"Bearer "+jwt));
        filter.filter(method,chain).block();assertThat(method.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        for(String id:List.of("12","019ad37d-5210-4ac1-8d81-fd7b78d4b010","019ad37d-5210-7ac1-7d81-fd7b78d4b010")){
            var notification=MockServerWebExchange.from(MockServerHttpRequest.patch("/api/v1/notifications/"+id+"/read").header(HttpHeaders.AUTHORIZATION,"Bearer "+jwt));
            filter.filter(notification,chain).block();assertThat(notification.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(forwarded).hasValue(0);
    }
    @Test void revokedManagementSessionStillRequiresAuthenticationBeforePolicy(){
        when(values.get("session:{7}:sid")).thenReturn(Mono.empty());
        var exchange=exchange(token("7",null,List.of("ADMINISTRADOR"),UUID.randomUUID().toString(),60,SECRET));
        filter.filter(exchange,chain).block();assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(forwarded).hasValue(0);
    }
    private MockServerWebExchange exchange(String token){return MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION,"Bearer "+token));}
    private String token(String subject,String issuer,List<String> roles,String sid,int seconds,String secret){
        var builder=Jwts.builder().subject(subject).issuer(issuer).claim("roles",roles).expiration(Date.from(Instant.now().plusSeconds(seconds)));
        if(sid!=null)builder.claim("sid",sid);return builder.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }
}
