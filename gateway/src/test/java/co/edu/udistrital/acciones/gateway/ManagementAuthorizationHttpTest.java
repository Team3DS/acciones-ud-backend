package co.edu.udistrital.acciones.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/** Real Netty requests must be rejected before the isolated upstream receives them. */
@SpringBootTest(classes=GatewayApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"app.jwt-secret=management-http-test-secret-at-least-thirty-two-bytes",
                "management.health.redis.enabled=false","management.health.rabbit.enabled=false","logging.level.root=WARN"})
class ManagementAuthorizationHttpTest {
    private static final String SECRET="management-http-test-secret-at-least-thirty-two-bytes";
    private static final AtomicInteger REACHED=new AtomicInteger();
    private static final DisposableServer BACKEND=HttpServer.create().host("127.0.0.1").port(0)
            .handle((request,response)->{REACHED.incrementAndGet();return response.sendString(Mono.just("isolated-upstream"));}).bindNow();
    private static final String SID=UUID.randomUUID().toString();
    @LocalServerPort int port;
    @MockBean ReactiveStringRedisTemplate redis;
    @MockBean ReactiveValueOperations<String,String> values;
    WebTestClient client;

    @DynamicPropertySource static void routes(DynamicPropertyRegistry registry){
        registry.add("spring.cloud.gateway.routes[0].id",()->"management-isolated-probe");
        registry.add("spring.cloud.gateway.routes[0].order",()->-1000);
        registry.add("spring.cloud.gateway.routes[0].uri",()->"http://127.0.0.1:"+BACKEND.port());
        registry.add("spring.cloud.gateway.routes[0].predicates[0]",()->"Path=/api/v1/**");
    }
    @BeforeEach void setup(){
        REACHED.set(0);when(redis.opsForValue()).thenReturn(values);when(values.get("session:{7}:sid")).thenReturn(Mono.just(SID));
        client=WebTestClient.bindToServer().baseUrl("http://127.0.0.1:"+port).build();
    }
    @AfterAll static void stop(){BACKEND.disposeNow();}

    @Test void managementPostNeverReachesInvestmentUpstream(){
        for(String role:List.of("ADMINISTRADOR","DIRECTIVO"))for(String path:List.of("/api/v1/funds/deposits","/api/v1/orders","/api/v1/subscriptions")){
            client.post().uri(path).header("Authorization","Bearer "+token(List.of(role,"INVERSIONISTA")))
                    .bodyValue("{}").exchange().expectStatus().isForbidden();
        }
        assertThat(REACHED).hasValue(0);
    }
    @Test void encodedAndDotPathsDoNotReachUpstream(){
        for(String path:List.of("/api/v1/%6frders","/api/v1/admin/../funds/deposits","/api/v1/admin;x=1/users","/api/v1/admin/%252e%252e/funds")){
            var result=client.get().uri(URI.create("http://127.0.0.1:"+port+path))
                    .header("Authorization","Bearer "+token(List.of("ADMINISTRADOR"))).exchange().expectBody().returnResult();
            assertThat(result.getStatus()).as(path).isIn(HttpStatus.FORBIDDEN,HttpStatus.BAD_REQUEST);
        }
        assertThat(REACHED).hasValue(0);
    }
    @Test void allowedManagementAndInvestorCallsKeepTheirRoutes(){
        client.get().uri("/api/v1/admin/commissions").header("Authorization","Bearer "+token(List.of("ADMINISTRADOR")))
                .exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("isolated-upstream");
        client.get().uri("/api/v1/reports/dashboard?zone=America%2FBogota").header("Authorization","Bearer "+token(List.of("DIRECTIVO")))
                .exchange().expectStatus().isOk();
        client.post().uri("/api/v1/funds/deposits").header("Authorization","Bearer "+token(List.of("INVERSIONISTA")))
                .bodyValue("{}").exchange().expectStatus().isOk();
        assertThat(REACHED).hasValue(3);
    }
    private String token(List<String> roles){
        return Jwts.builder().subject("7").claim("roles",roles).claim("sid",SID)
                .expiration(Date.from(Instant.now().plusSeconds(120)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }
}
