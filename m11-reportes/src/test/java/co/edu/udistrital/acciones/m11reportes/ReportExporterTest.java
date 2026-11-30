package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.export.ReportExporter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ReportExporterTest {
    @Test void csvHasConsistentColumnsTotalsAndSignedCashFlow() {
        var report=report(2);String csv=new String(new ReportExporter().csv(report),StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF\"row_type\"");
        var lines=csv.substring(1).split("\r\n");
        for(String line:lines)assertThat(line.split(",",-1)).hasSize(20);
        assertThat(csv).contains("019b0000-0000-7000-8000-000000000001").doesNotContain("user_id");
        assertThat(csv).contains("\"TOTALS\"").contains("\"-102.00\"");
    }

    @Test void pdfPaginatesAllRowsAndIncludesPeriodTotals() throws Exception {
        byte[] bytes=new ReportExporter().pdf(report(40));
        try(var document=Loader.loadPDF(bytes)) {
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            String text=new PDFTextStripper().getText(document);
            assertThat(text).contains("2026-11-01 a 2026-11-27","Comisiones: USD 80.00","019b0000-0000-7000-8000-000000000028","Pagina 1").doesNotContain("Usuario: 7");
        }
        Path target=Path.of("target/report-export-sample.pdf");Files.createDirectories(target.getParent());Files.write(target,bytes);
    }

    private TransactionReport report(int count) {
        var rows=new ArrayList<Execution>();for(int i=1;i<=count;i++)rows.add(ReportServiceTest.row(i,"COMPRA","100.00","2.00",null));
        var service=new ReportService(null,Clock.systemUTC());var period=ReportPeriod.dates("2026-11-01","2026-11-27","America/Bogota",Clock.systemUTC());
        return new TransactionReport(7,period,"USD",rows,service.totals(rows),Instant.parse("2026-11-27T15:00:00Z"),40);
    }
}
