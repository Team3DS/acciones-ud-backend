package co.edu.udistrital.acciones.m11reportes.application;

import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.ReportingSource;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReportService {
    private final ReportingSource source;
    private final Clock clock;
    public ReportService(ReportingSource source,Clock clock) { this.source=source; this.clock=clock; }

    public TransactionReport transactions(long userId, ReportPeriod period, String symbol,String market,String sector) {
        var data=source.transactions(userId,period);
        var rows=data.rows().stream().filter(row -> matches(symbol,row.symbol()) && matches(market,row.market()) && matches(sector,row.sector())).toList();
        return new TransactionReport(userId,period,"USD",rows,totals(rows),clock.instant(),data.snapshotId());
    }

    public PnlReport pnl(long userId,ReportPeriod period) {
        TransactionReport report=transactions(userId,period,null,null,null);
        var totals=report.totals();
        return new PnlReport(userId,period,"USD",totals.realizedGross(),totals.commissions(),totals.realizedGross()==null?null:money(totals.realizedGross().subtract(totals.commissions())),
            totals.pendingRealizedExecutions(),source.portfolio(userId),"CURRENT",false);
    }

    public MonthlyReport monthly(long userId,YearMonth month,String zone) {
        ReportPeriod period=ReportPeriod.month(month,zone,clock);
        PnlReport report=pnl(userId,period);
        if (report.pendingRealizedExecutions()>0) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Hay ejecuciones pendientes de confirmar su base de costo.");
        JsonNode portfolio=report.portfolio();
        StringBuilder assets=new StringBuilder("Posiciones actuales consultadas el ").append(clock.instant()).append(". No representan un corte histórico del mes. ");
        if (portfolio.path("positions").isEmpty()) assets.append("No hay posiciones abiertas.");
        else portfolio.path("positions").forEach(position -> assets.append(position.path("symbol").asText()).append(": ")
            .append(position.path("quantity").asText()).append(" acciones; "));
        return new MonthlyReport(userId,month.toString(),period,"USD",report.realizedGross(),report.commissions(),assets.toString(),
            "Promedio ponderado confirmado por M6; ganancias brutas realizadas antes de comisiones; valoración de posiciones actual.");
    }

    public Dashboard dashboard(ReportPeriod period) {
        var data=source.transactions(null,period);
        JsonNode users=source.users(period);
        JsonNode previous=source.users(period.previous());
        long currentCount=users.get("registeredInPeriod").longValue();
        long previousCount=previous.get("registeredInPeriod").longValue();
        long absolute=currentCount-previousCount;
        BigDecimal percent=previousCount==0?null:BigDecimal.valueOf(absolute).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(previousCount),2,RoundingMode.HALF_UP);
        var totals=totals(data.rows());
        return new Dashboard(period,"USD",users.get("registeredUsers").longValue(),users.get("activeUsers").longValue(),
            totals.operations(),totals.gross(),totals.commissions(),users.get("byLevel"),groups(data.rows(),true),groups(data.rows(),false),
            new Growth(currentCount,previousCount,absolute,percent),
            "Activos: estado ACTIVO en M1. Volumen: bruto de ejecuciones únicas en el periodo. Mercado/sector: clasificación actual M3; UNKNOWN indica ausencia de clasificación. Crecimiento: altas frente al periodo anterior de igual número de días.");
    }

    public TransactionReport.Totals totals(List<Execution> rows) {
        BigDecimal gross=BigDecimal.ZERO,fees=BigDecimal.ZERO,purchases=BigDecimal.ZERO,sales=BigDecimal.ZERO,cash=BigDecimal.ZERO,realized=BigDecimal.ZERO;
        long quantity=0; int pending=0;
        for (Execution row:rows) {
            gross=gross.add(row.gross()); fees=fees.add(row.commission()); quantity+=row.quantity();
            if ("COMPRA".equals(row.side())) { purchases=purchases.add(row.gross()); cash=cash.subtract(row.net()); }
            else { sales=sales.add(row.gross()); cash=cash.add(row.net()); if(row.realizedGross()==null)pending++; else realized=realized.add(row.realizedGross()); }
        }
        return new TransactionReport.Totals(rows.size(),quantity,money(gross),money(fees),money(purchases),money(sales),money(cash),pending>0?null:money(realized),pending);
    }

    private List<Breakdown> groups(List<Execution> rows,boolean byMarket) {
        Map<String,List<Execution>> grouped=new TreeMap<>();
        for(Execution row:rows) { String key=byMarket?row.market():row.sector(); grouped.computeIfAbsent(key==null?"UNKNOWN":key,k->new ArrayList<>()).add(row); }
        return grouped.entrySet().stream().map(entry -> { var total=totals(entry.getValue()); return new Breakdown(byMarket?entry.getKey():null,byMarket?null:entry.getKey(),entry.getValue().stream().map(Execution::userId).distinct().count(),total.operations(),total.gross(),total.commissions()); }).toList();
    }

    private boolean matches(String filter,String value) { return filter==null || filter.equalsIgnoreCase(value); }
    private BigDecimal money(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
    public record PnlReport(long userId,ReportPeriod period,String currency,BigDecimal realizedGross,BigDecimal commissions,
        BigDecimal realizedNetAfterPeriodCommissions,int pendingRealizedExecutions,JsonNode portfolio,String valuationScope,boolean historicalUnrealizedAvailable) {}
    public record MonthlyReport(long userId,String month,ReportPeriod period,String currency,BigDecimal grossProfit,BigDecimal commissions,String assetsSummary,String definition) {}
    public record Growth(long currentPeriodRegistered,long previousPeriodRegistered,long absolute,BigDecimal percent) {}
    public record Breakdown(String market,String sector,long users,int transactions,BigDecimal volume,BigDecimal commissions) {}
    public record Dashboard(ReportPeriod period,String currency,long registeredUsers,long activeUsers,int transactions,BigDecimal volume,
        BigDecimal commissions,JsonNode byLevel,List<Breakdown> byMarket,List<Breakdown> bySector,Growth growth,String definition) {}
}
