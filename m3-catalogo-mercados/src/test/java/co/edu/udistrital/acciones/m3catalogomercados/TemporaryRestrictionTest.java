package co.edu.udistrital.acciones.m3catalogomercados;

import co.edu.udistrital.acciones.m3catalogomercados.application.port.out.CatalogoRepositoryPort;
import co.edu.udistrital.acciones.m3catalogomercados.application.service.*;
import co.edu.udistrital.acciones.m3catalogomercados.domain.*;
import java.time.Instant;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@Testcontainers
class TemporaryRestrictionTest {
    @Container static final PostgreSQLContainer<?> POSTGRES=new PostgreSQLContainer<>("postgres:16-alpine");
    static JdbcTemplate jdbc;static TransactionTemplate transaction;
    RestrictionService restrictions;CatalogoRepositoryPort catalog;
    @BeforeAll static void setup(){var data=new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());Flyway.configure().dataSource(data).load().migrate();jdbc=new JdbcTemplate(data);transaction=new TransactionTemplate(new DataSourceTransactionManager(data));}
    @BeforeEach void before(){jdbc.update("DELETE FROM trading_restriction");catalog=mock(CatalogoRepositoryPort.class);restrictions=new RestrictionService(jdbc,catalog);}

    @Test void marketRestrictionHonorsInclusiveStartExclusiveEndAndCancellation() {
        var market=new Mercado((short)2,"NASDAQ","Nasdaq","XNAS","America/New_York","USD",true);
        when(catalog.buscarMercado("NASDAQ")).thenReturn(Optional.of(market));
        Instant from=Instant.parse("2026-11-27T15:00:00Z"),to=from.plusSeconds(3600);
        var request=new RestrictionService.Change("MARKET","NASDAQ",null,from,to,"Ventana temporal");
        var created=transaction.execute(status->restrictions.create(request,"key",9));
        assertThat(restrictions.isRestricted("AAPL","NASDAQ",from.minusSeconds(1))).isFalse();
        assertThat(restrictions.isRestricted("AAPL","NASDAQ",from)).isTrue();assertThat(restrictions.isRestricted("AAPL","NYSE",from)).isFalse();
        assertThat(restrictions.isRestricted("AAPL","NASDAQ",to)).isFalse();
        var replay=transaction.execute(status->restrictions.create(request,"key",9));assertThat(replay.get("id")).isEqualTo(created.get("id"));
        transaction.execute(status->restrictions.cancel((UUID)created.get("id"),9));assertThat(restrictions.isRestricted("AAPL","NASDAQ",from)).isFalse();
    }

    @Test void instrumentRestrictionIsEnforcedByCatalogValidation() {
        var market=new Mercado((short)2,"NASDAQ","Nasdaq","XNAS","America/New_York","USD",true);
        var instrument=new Instrumento(1,"AAPL","Apple",true,market,new Sector((short)1,"TECHNOLOGY","Tecnología",null));
        when(catalog.buscarPorSimbolos(List.of("AAPL"),"NASDAQ")).thenReturn(List.of(instrument));
        Instant now=Instant.now();var request=new RestrictionService.Change("INSTRUMENT","AAPL","NASDAQ",now.minusSeconds(60),now.plusSeconds(3600),"Revisión");
        transaction.execute(status->restrictions.create(request,"key",9));
        var result=new CatalogoService(catalog,restrictions).validar(List.of("AAPL"),"NASDAQ").getFirst();
        assertThat(result.valid()).isFalse();assertThat(result.reason()).isEqualTo(MotivoElegibilidad.RESTRICCION_TEMPORAL);
        assertThat(restrictions.isRestricted("MSFT","NASDAQ",now)).isFalse();
    }
}
