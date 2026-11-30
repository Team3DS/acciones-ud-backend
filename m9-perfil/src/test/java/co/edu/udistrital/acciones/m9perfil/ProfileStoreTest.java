package co.edu.udistrital.acciones.m9perfil;

import co.edu.udistrital.acciones.m9perfil.domain.*;
import co.edu.udistrital.acciones.m9perfil.infrastructure.persistence.ProfileStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class ProfileStoreTest {
    @Container static final PostgreSQLContainer<?> POSTGRES=new PostgreSQLContainer<>("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static ProfileStore store;
    static TransactionTemplate transaction;

    @BeforeAll static void setup() {
        var data=new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
        Flyway.configure().dataSource(data).load().migrate();
        jdbc=new JdbcTemplate(data);
        transaction=new TransactionTemplate(new DataSourceTransactionManager(data));
        store=new ProfileStore(jdbc,new ObjectMapper().findAndRegisterModules(),Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"),ZoneOffset.UTC));
    }

    @BeforeEach void clear() { jdbc.update("DELETE FROM profile_preferences"); }

    @Test void persistsPreferencesAndRejectsLostUpdates() {
        assertThat(store.get(17).version()).isZero();
        ProfilePreferences saved=transaction.execute(status->store.save(17,update(0,7)));
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.secondOtpThreshold()).isEqualByComparingTo("500.00");
        assertThat(saved.markets()).containsExactly("NASDAQ");
        assertThatThrownBy(()->transaction.execute(status->store.save(17,update(0,9))))
            .isInstanceOfSatisfying(ResponseStatusException.class,ex->assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(store.get(17).dailyOrderLimit()).isEqualTo(7);
    }

    @Test void registrationSeedIsIdempotentAndCannotOverwriteEditedPreferences() {
        transaction.execute(status->store.seed(17,List.of("NYSE"),List.of("TECHNOLOGY")));
        transaction.execute(status->store.save(17,update(1,7)));
        ProfilePreferences repeated=transaction.execute(status->store.seed(17,List.of("NYSE"),List.of("TECHNOLOGY")));
        assertThat(repeated.markets()).containsExactly("NASDAQ");
        assertThat(repeated.version()).isEqualTo(2);
    }

    @Test void concurrentFirstWritesAllowExactlyOneWinner() throws Exception {
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> task=()->{start.await();try{transaction.execute(status->store.save(17,update(0,7)));return true;}catch(ResponseStatusException ex){return false;}};
            var first=pool.submit(task);var second=pool.submit(task);start.countDown();
            assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
            assertThat(store.get(17).version()).isEqualTo(1);
        }
    }

    @Test void preferencesRemainIsolatedByOwner() {
        transaction.execute(status->store.save(17,update(0,7)));
        assertThat(store.get(18).markets()).isEmpty();
        assertThat(store.get(18).dailyOrderLimit()).isNull();
    }

    private PreferenceUpdate update(long version,int limit) { return new PreferenceUpdate(List.of("NASDAQ"),List.of("TECHNOLOGY"),"LIMIT",limit,new BigDecimal("500.00"),"America/Bogota",version); }
}
