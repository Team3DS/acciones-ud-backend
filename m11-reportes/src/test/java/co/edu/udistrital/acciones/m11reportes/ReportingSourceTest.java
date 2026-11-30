package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.domain.ReportPeriod;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.JwtTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class ReportingSourceTest {
    private HttpServer server;
    private ReportingSource source;
    private final AtomicReference<String> mode=new AtomicReference<>("normal");
    private final AtomicReference<String> authorization=new AtomicReference<>();

    @BeforeEach void start() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String path=exchange.getRequestURI().getPath();String body;
            if(path.startsWith("/internal/reporting/transactions")) {
                String user="wrong-owner".equals(mode.get())?"8":"fractional-owner".equals(mode.get())?"7.5":"7";
                String gross="bad-money".equals(mode.get())?"999":"100";
                String quantity="fractional-quantity".equals(mode.get())?"1.5":"1";
                body="{\"snapshotId\":1,\"nextAfterId\":1,\"hasMore\":false,\"content\":[{\"executionId\":1,\"orderId\":2,\"executionPublicId\":\"019b0000-0000-7000-8000-000000000001\",\"orderPublicId\":\"019b0000-0000-7001-8000-000000000002\",\"userId\":"+user+",\"symbol\":\"AAPL\",\"side\":\"COMPRA\",\"quantity\":"+quantity+",\"price\":100,\"gross\":"+gross+",\"commission\":2,\"net\":102,\"executedAt\":\"2026-11-20T15:00:00Z\",\"market\":\"NASDAQ\",\"realizedGross\":0}]}";
            } else body="{\"symbol\":\"AAPL\",\"market\":{\"code\":\"NASDAQ\"},\"sector\":{\"code\":\"TECHNOLOGY\"}}";
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
        });server.start();
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        source=new ReportingSource(new RemoteClient(),new JwtTokens("source-tests-secret-at-least-thirty-two-bytes",Clock.systemUTC()),base,base,base,base);
    }
    @AfterEach void stop(){server.stop(0);}

    @Test void readsRealHttpContractAndRenewsScopedServiceJwt() {
        var rows=source.transactions(7L,period());assertThat(rows.rows()).hasSize(1);
        assertThat(rows.rows().getFirst().sector()).isEqualTo("TECHNOLOGY");
        var token=new JwtTokens("source-tests-secret-at-least-thirty-two-bytes",Clock.systemUTC()).parse(authorization.get().substring(7));
        assertThat(token.userId()).isEqualTo(900000011L);assertThat(token.issuer()).isEqualTo("m11-reportes");
    }

    @Test void refusesCrossOwnerRowsFromSource() { mode.set("wrong-owner");assertThatThrownBy(()->source.transactions(7L,period())).isInstanceOf(ResponseStatusException.class); }
    @Test void refusesMoneyThatDoesNotReconcile() { mode.set("bad-money");assertThatThrownBy(()->source.transactions(7L,period())).isInstanceOf(ResponseStatusException.class); }
    @Test void fractionalOwnerCannotBeTruncatedIntoValidIdentity(){mode.set("fractional-owner");assertThatThrownBy(()->source.transactions(7L,period())).isInstanceOf(ResponseStatusException.class);}
    @Test void fractionalQuantityCannotBeTruncatedIntoShares(){mode.set("fractional-quantity");assertThatThrownBy(()->source.transactions(7L,period())).isInstanceOf(ResponseStatusException.class);}
    private ReportPeriod period(){return ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",Clock.systemUTC());}
}
