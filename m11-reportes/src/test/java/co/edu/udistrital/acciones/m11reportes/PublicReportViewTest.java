package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.rest.PublicReportView;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class PublicReportViewTest {
    @Test void transactionJsonContainsOnlyPublicReferencesAndNoCursorOrOwnerKey() throws Exception {
        var row=ReportServiceTest.row(123,"COMPRA","100","2",null);
        var service=new ReportService(null,Clock.systemUTC());
        var period=ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",Clock.systemUTC());
        var report=new TransactionReport(7,period,"USD",List.of(row),service.totals(List.of(row)),Instant.now(),9876);
        var json=new ObjectMapper().findAndRegisterModules().valueToTree(PublicReportView.transactions(report));
        assertThat(json.has("userId")).isFalse();assertThat(json.has("snapshotId")).isFalse();
        var execution=json.path("operations").get(0);
        assertThat(execution.path("executionId").asText()).isEqualTo(row.executionPublicId().toString());
        assertThat(execution.path("orderId").asText()).isEqualTo(row.orderPublicId().toString());
        assertThat(execution.has("userId")).isFalse();assertThat(execution.has("executionPublicId")).isFalse();
        assertThat(json.path("totals").path("gross").decimalValue()).isEqualByComparingTo("100");
    }

    @Test void pnlRemovesInternalPortfolioKeysWithoutChangingAmounts() throws Exception {
        var mapper=new ObjectMapper();var data=mapper.readTree("{\"userId\":7,\"totalValue\":125,\"positions\":[{\"id\":1,\"symbol\":\"AAPL\",\"quantity\":2,\"marketValue\":125}]}");
        var period=ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",Clock.systemUTC());
        var projected=PublicReportView.pnl(new ReportService.PnlReport(7,period,"USD",BigDecimal.ONE,BigDecimal.ZERO,BigDecimal.ONE,0,data,"CURRENT",false));
        assertThat(projected.portfolio().has("userId")).isFalse();assertThat(projected.portfolio().path("positions").get(0).has("id")).isFalse();
        assertThat(projected.portfolio().path("positions").get(0).path("quantity").intValue()).isEqualTo(2);
        assertThat(data.has("userId")).isTrue();
    }
}
