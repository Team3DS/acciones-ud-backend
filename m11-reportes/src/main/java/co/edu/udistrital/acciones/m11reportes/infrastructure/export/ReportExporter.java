package co.edu.udistrital.acciones.m11reportes.infrastructure.export;

import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.rest.PublicReportView;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.springframework.stereotype.Component;

@Component
public class ReportExporter {
    public byte[] csv(TransactionReport report) {
        StringBuilder output=new StringBuilder("\uFEFF");
        line(output,List.of("row_type","execution_id","order_id","period_from","period_to_inclusive","zone","currency","executed_at_utc","executed_at_local","symbol","market","sector","side","quantity","price_USD","gross_USD","commission_USD","net_USD","cash_flow_USD","realized_gross_USD"));
        for(Execution row:report.operations()) line(output,Arrays.asList("EXECUTION",PublicReportView.reference(row.executionPublicId()),PublicReportView.reference(row.orderPublicId()),report.period().from(),report.period().to(),
                report.period().zoneId(),"USD",row.executedAt(),row.executedAt().atZone(ZoneId.of(report.period().zoneId())),row.symbol(),row.market(),row.sector(),row.side(),
                row.quantity(),row.price(),row.gross(),row.commission(),row.net(),"COMPRA".equals(row.side())?row.net().negate():row.net(),row.realizedGross()));
        BigDecimal net=report.operations().stream().map(Execution::net).reduce(BigDecimal.ZERO,BigDecimal::add);
        line(output,Arrays.asList("TOTALS",null,null,report.period().from(),report.period().to(),report.period().zoneId(),"USD",null,null,null,null,null,null,
                report.totals().quantity(),null,report.totals().gross(),report.totals().commissions(),net,report.totals().netCashFlow(),report.totals().realizedGross()));
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] pdf(TransactionReport report) {
        try(PDDocument document=new PDDocument(); ByteArrayOutputStream output=new ByteArrayOutputStream()) {
            PDFont regular=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            List<String> lines=new ArrayList<>();
            lines.add("Acciones UD | Reporte de operaciones");
            lines.add("Cuenta personal | Moneda: USD");
            lines.add("Periodo: "+report.period().from()+" a "+report.period().to()+" (ambos incluidos)");
            lines.add("Zona: "+report.period().zoneId()+" | Generado: "+report.generatedAt());
            lines.add("Ejecuciones: "+report.totals().operations()+" | Volumen bruto: USD "+report.totals().gross());
            lines.add("Comisiones: USD "+report.totals().commissions()+" | Flujo neto: USD "+report.totals().netCashFlow());
            lines.add("P&L bruto realizado: "+(report.totals().realizedGross()==null?"Pendiente de confirmacion de costo":"USD "+report.totals().realizedGross()));
            lines.add("");
            if(report.operations().isEmpty()) lines.add("No hay ejecuciones en este periodo con los filtros seleccionados.");
            for(Execution row:report.operations()) {
                lines.add("Ejecucion "+PublicReportView.reference(row.executionPublicId())+" | Orden "+PublicReportView.reference(row.orderPublicId())+" | "+row.symbol()+" | "+row.side()+" | "+row.quantity()+" acciones");
                lines.add("Fecha UTC: "+row.executedAt()+" | Mercado: "+Objects.toString(row.market(),"Sin dato")+" | Sector: "+Objects.toString(row.sector(),"Sin dato"));
                lines.add("Precio: USD "+row.price()+" | Bruto: USD "+row.gross()+" | Comision: USD "+row.commission()+" | Neto: USD "+row.net());
                lines.add("");
            }
            lines.add("Compra: neto debitado = bruto + comision. Venta: neto acreditado = bruto - comision.");
            lines.add("P&L realizado usa el costo promedio ponderado confirmado por M6, antes de comisiones.");
            lines.add("Mercado y sector corresponden al catalogo actual. No se incluyen ordenes sin ejecucion.");
            List<String> wrapped=new ArrayList<>();
            for(String text:lines) wrap(text,regular,10,495,wrapped);
            int perPage=48;
            for(int start=0;start<wrapped.size();start+=perPage) {
                PDPage page=new PDPage(PDRectangle.A4); document.addPage(page);
                try(PDPageContentStream stream=new PDPageContentStream(document,page)) {
                    stream.beginText(); stream.setFont(regular,10); stream.setLeading(14); stream.newLineAtOffset(50,790);
                    for(int i=start;i<Math.min(start+perPage,wrapped.size());i++) { stream.showText(wrapped.get(i)); stream.newLine(); }
                    stream.endText(); stream.beginText(); stream.setFont(bold,9); stream.newLineAtOffset(50,35);
                    stream.showText("Acciones UD | USD | Pagina "+(document.getNumberOfPages())); stream.endText();
                }
            }
            document.getDocumentInformation().setTitle("Reporte de operaciones Acciones UD");
            document.save(output); return output.toByteArray();
        } catch(IOException ex) { throw new IllegalStateException("No fue posible generar el PDF.",ex); }
    }

    private void wrap(String input,PDFont font,float size,float width,List<String> output) throws IOException {
        StringBuilder line=new StringBuilder();
        for(String word:input.split(" ",-1)) {
            String candidate=line.isEmpty()?word:line+" "+word;
            if(!line.isEmpty() && font.getStringWidth(candidate)*size/1000>width) { output.add(line.toString()); line.setLength(0); }
            if(!line.isEmpty())line.append(' '); line.append(word);
        }
        output.add(line.toString());
    }

    private void line(StringBuilder output,List<?> values) {
        for(int i=0;i<values.size();i++) {
            if(i>0)output.append(','); Object value=values.get(i); String text=value==null?"":value.toString();
            if(!(value instanceof Number) && text.matches("^[=+@\\-\\t\\r].*"))text="'"+text;
            output.append('"').append(text.replace("\"","\"\"")).append('"');
        }
        output.append("\r\n");
    }
}
