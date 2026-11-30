package co.edu.udistrital.acciones.m13administracion;

import co.edu.udistrital.acciones.m13administracion.infrastructure.persistence.AdminAuditStore;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class AdminAuditStoreTest {
    @Container static final PostgreSQLContainer<?> POSTGRES=new PostgreSQLContainer<>("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static AdminAuditStore audit;
    static ObjectMapper mapper=new ObjectMapper();
    @BeforeAll static void setup() {
        var data=new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
        Flyway.configure().dataSource(data).load().migrate();jdbc=new JdbcTemplate(data);
        audit=new AdminAuditStore(jdbc,mapper,new DataSourceTransactionManager(data));
    }
    @BeforeEach void clear() { jdbc.update("DELETE FROM admin_action"); }

    @Test void retriesReturnOriginalResultWithoutRepeatingRemoteCommand() {
        var calls=new AtomicInteger();var command=mapper.createObjectNode().put("rate",0.02);
        var response=mapper.createObjectNode().put("id",5);
        var first=audit.perform(9,"same","commissions/NYSE",command,()->{calls.incrementAndGet();return response;});
        var second=audit.perform(9,"same","commissions/NYSE",command,()->{calls.incrementAndGet();return response;});
        assertThat(second).isEqualTo(first);assertThat(calls).hasValue(1);
        assertThat(audit.list(0,10)).hasSize(1).first().extracting(row->row.get("status")).isEqualTo("SUCCEEDED");
    }

    @Test void changedActorResourceOrPayloadCannotReuseKey() {
        var command=mapper.createObjectNode().put("rate",0.02);
        audit.perform(9,"key","commissions/NYSE",command,()->command);
        assertThatThrownBy(()->audit.perform(10,"key","commissions/NYSE",command,()->command)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->audit.perform(9,"key","commissions/NASDAQ",command,()->command)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->audit.perform(9,"key","commissions/NYSE",mapper.createObjectNode().put("rate",0.03),()->command)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void failedCommandIsAuditedAndCanBeRetried() {
        var command=mapper.createObjectNode().put("estado","BLOQUEADO");
        assertThatThrownBy(()->audit.perform(9,"key","users/7/status",command,()->{throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);})).isInstanceOf(ResponseStatusException.class);
        assertThat(audit.list(0,10).getFirst().get("status")).isEqualTo("FAILED");
        audit.perform(9,"key","users/7/status",command,()->command);
        assertThat(audit.list(0,10).getFirst().get("status")).isEqualTo("SUCCEEDED");
    }

    @Test void concurrentRequestsInvokeOwnerOnlyOnce() throws Exception {
        var calls=new AtomicInteger();var command=mapper.createObjectNode().put("enabled",false);var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<JsonNode> task=()->{start.await();return audit.perform(9,"key","markets/NYSE",command,()->{calls.incrementAndGet();return command;});};
            var first=pool.submit(task);var second=pool.submit(task);start.countDown();
            assertThat(first.get(10,TimeUnit.SECONDS)).isEqualTo(second.get(10,TimeUnit.SECONDS));assertThat(calls).hasValue(1);
        }
    }
}
