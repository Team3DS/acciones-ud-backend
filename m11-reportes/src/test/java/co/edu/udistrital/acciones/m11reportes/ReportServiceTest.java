package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.ReportingSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportServiceTest {
    private final ReportingSource source=mock(ReportingSource.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"),ZoneOffset.UTC);
    private final ReportService service=new ReportService(source,clock);

    @Test void totalsReconcilePurchasesSalesCommissionsAndCashFlow() {
        var totals=service.totals(List.of(row(1,"COMPRA","100","2",null),row(2,"VENTA","120","2.40","20")));
        assertThat(totals.gross()).isEqualByComparingTo("220.00");assertThat(totals.commissions()).isEqualByComparingTo("4.40");
        assertThat(totals.netCashFlow()).isEqualByComparingTo("15.60");assertThat(totals.realizedGross()).isEqualByComparingTo("20.00");
    }

    @Test void missingSaleCostMakesRealizedPnlUnavailable() {
        var totals=service.totals(List.of(row(1,"VENTA","120","2.40",null)));
        assertThat(totals.realizedGross()).isNull();assertThat(totals.pendingRealizedExecutions()).isEqualTo(1);
        assertThat(totals.commissions()).isEqualByComparingTo("2.40");
    }

    @Test void filtersPreserveSourceOwnershipAndTotals() {
        var period=ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",clock);
        when(source.transactions(7L,period)).thenReturn(new ReportingSource.SourceRows(List.of(row(1,"COMPRA","100","2",null)),9));
        var report=service.transactions(7,period,"AAPL","NASDAQ","TECHNOLOGY");
        assertThat(report.operations()).hasSize(1);assertThat(report.snapshotId()).isEqualTo(9);assertThat(report.userId()).isEqualTo(7);
        assertThat(service.transactions(7,period,"MSFT",null,null).operations()).isEmpty();
    }

    @Test void localInclusiveDayUsesDstAwareUtcBounds() {
        var summer=ReportPeriod.dates("2026-07-01","2026-07-01","America/New_York",clock);
        var winter=ReportPeriod.dates("2026-11-01","2026-11-01","America/New_York",clock);
        assertThat(summer.fromInclusive()).isEqualTo(Instant.parse("2026-07-01T04:00:00Z"));
        assertThat(Duration.between(winter.fromInclusive(),winter.toExclusive()).toHours()).isEqualTo(25);
    }

    @Test void monthlyReportsRejectOpenMonth() { assertThatThrownBy(()->service.monthly(7,YearMonth.of(2026,11),"America/Bogota")).isInstanceOf(IllegalArgumentException.class); }

    @Test void dashboardCountsExecutionsAndDistinctUsersWithoutJoinMultiplication() throws Exception {
        var period=ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",clock);
        var json=new ObjectMapper().readTree("{\"registeredUsers\":50,\"activeUsers\":40,\"registeredInPeriod\":5,\"byLevel\":[{\"level\":\"PRINCIPIANTE\",\"count\":50}]}");
        when(source.transactions(null,period)).thenReturn(new ReportingSource.SourceRows(List.of(row(1,"COMPRA","100","2",null),row(2,"VENTA","120","2.4","20")),9));
        when(source.users(period)).thenReturn(json);when(source.users(period.previous())).thenReturn(json);
        var result=service.dashboard(period);
        assertThat(result.transactions()).isEqualTo(2);assertThat(result.byMarket().getFirst().users()).isEqualTo(1);
        assertThat(result.byMarket().getFirst().volume()).isEqualByComparingTo("220");assertThat(result.growth().percent()).isEqualByComparingTo("0.00");
    }

    static Execution row(long id,String side,String gross,String commission,String realized) {
        BigDecimal amount=new BigDecimal(gross),fee=new BigDecimal(commission);
        return new Execution(id,id,7,"AAPL",side,1,amount,amount,fee,"COMPRA".equals(side)?amount.add(fee):amount.subtract(fee),
            Instant.parse("2026-11-20T15:00:00Z"),"NASDAQ","TECHNOLOGY","NASDAQ",realized==null?null:new BigDecimal(realized),
            java.util.UUID.fromString("019b0000-0000-7000-8000-"+String.format("%012x",id)), java.util.UUID.fromString("019b0000-0000-7001-8000-"+String.format("%012x",id)));
    }
}
