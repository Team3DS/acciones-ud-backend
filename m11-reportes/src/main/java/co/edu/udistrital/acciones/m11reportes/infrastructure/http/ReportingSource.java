package co.edu.udistrital.acciones.m11reportes.infrastructure.http;

import co.edu.udistrital.acciones.m11reportes.domain.*;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.JwtTokens;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ReportingSource {
    private final RemoteClient remote;
    private final JwtTokens tokens;
    private final String orders;
    private final String catalog;
    private final String identity;
    private final String portfolio;

    public ReportingSource(RemoteClient remote, JwtTokens tokens, @Value("${app.m5-base-url}") String orders,
            @Value("${app.m3-base-url}") String catalog, @Value("${app.m1-base-url}") String identity,
            @Value("${app.m6-base-url}") String portfolio) {
        this.remote=remote; this.tokens=tokens; this.orders=orders; this.catalog=catalog; this.identity=identity; this.portfolio=portfolio;
    }

    public SourceRows transactions(Long userId, ReportPeriod period) {
        List<Execution> result = new ArrayList<>();
        Map<String, Classification> metadata = new HashMap<>();
        long after = 0;
        Set<Long> seen=new HashSet<>();
        Long snapshot = null;
        for (int page=0; page<201; page++) {
            Map<String,Object> parameters = new HashMap<>();
            parameters.put("from", period.fromInclusive()); parameters.put("to", period.toExclusive());
            parameters.put("size", 500); parameters.put("afterId", after);
            if (userId != null) parameters.put("userId", userId);
            if (snapshot != null) parameters.put("throughId", snapshot);
            JsonNode data = remote.get(orders,"/internal/reporting/transactions",serviceToken(),parameters);
            if (data == null || !data.path("content").isArray() || !integralLong(data.path("snapshotId"))
                    || !data.path("hasMore").isBoolean() || !integralLong(data.path("nextAfterId"))) unavailable();
            long receivedSnapshot = data.get("snapshotId").longValue();
            if (snapshot != null && snapshot != receivedSnapshot) unavailable();
            snapshot = receivedSnapshot;
            for (JsonNode row : data.get("content")) {
                requireRow(row);
                if (userId != null && row.get("userId").longValue()!=userId) unavailable();
                if(!seen.add(row.get("executionId").longValue()))unavailable();
                Instant executed;
                try{executed=Instant.parse(row.get("executedAt").asText());}catch(java.time.format.DateTimeParseException ex){unavailable();return null;}
                if(executed.isBefore(period.fromInclusive()) || !executed.isBefore(period.toExclusive()))unavailable();
                String symbol = row.get("symbol").asText();
                Classification classification = metadata.computeIfAbsent(symbol, this::classification);
                result.add(new Execution(row.get("executionId").longValue(),row.get("orderId").longValue(),row.get("userId").longValue(),
                    symbol,row.get("side").asText(),row.get("quantity").intValue(),row.get("price").decimalValue(),row.get("gross").decimalValue(),
                    row.get("commission").decimalValue(),row.get("net").decimalValue(),executed,
                    classification.market(),classification.sector(),row.path("market").isTextual()?row.get("market").asText():null,
                    row.path("realizedGross").isNumber()?row.get("realizedGross").decimalValue():null,
                    publicReference(row.path("executionPublicId")), publicReference(row.path("orderPublicId"))));
            }
            if (!data.get("hasMore").booleanValue()) return new SourceRows(List.copyOf(result), snapshot);
            long next = data.get("nextAfterId").longValue();
            if (next<=after || result.size()>100000) unavailable();
            after = next;
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"El periodo supera el límite de exportación. Reduzca el rango.");
    }

    public JsonNode users(ReportPeriod period) {
        JsonNode result = remote.get(identity,"/internal/reporting/users",serviceToken(),Map.of("from",period.fromInclusive(),"to",period.toExclusive()));
        if (result==null || !integralLong(result.path("registeredUsers")) || !integralLong(result.path("registeredInPeriod"))
                || !integralLong(result.path("activeUsers")) || !result.path("byLevel").isArray()) unavailable();
        return result;
    }

    public JsonNode portfolio(long userId) {
        JsonNode result = remote.get(portfolio,"/api/v1/portfolio/"+userId,serviceToken(),Map.of());
        if (result==null || !result.path("positions").isArray() || !integralLong(result.path("userId")) || result.path("userId").longValue()!=userId) unavailable();
        return result;
    }

    private Classification classification(String symbol) {
        if (!symbol.matches("[A-Z0-9][A-Z0-9.-]{0,19}")) { unavailable(); }
        try {
            JsonNode data=remote.get(catalog,"/api/v1/instruments/"+symbol,serviceToken(),Map.of());
            if (data==null || !symbol.equals(data.path("symbol").asText())) unavailable();
            return new Classification(text(data.path("market").path("code")),text(data.path("sector").path("code")));
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode().value()==404) return new Classification(null,null);
            throw ex;
        }
    }

    private void requireRow(JsonNode row) {
        for(String key:List.of("executionId","orderId","userId"))if(!integralLong(row.path(key)) || row.get(key).longValue()<1)unavailable();
        if(!row.path("quantity").isIntegralNumber() || !row.get("quantity").canConvertToInt())unavailable();
        for (String key : List.of("price","gross","commission","net"))
            if (!row.path(key).isNumber()) unavailable();
        if (!Set.of("COMPRA","VENTA").contains(row.path("side").asText()) || !row.path("executedAt").isTextual()
                || !row.path("symbol").isTextual() || row.get("quantity").asInt()<1 || row.get("price").decimalValue().signum()<=0
                || row.get("commission").decimalValue().signum()<0) unavailable();
        BigDecimal expected = row.get("price").decimalValue().multiply(BigDecimal.valueOf(row.get("quantity").longValue())).setScale(2,java.math.RoundingMode.HALF_UP);
        BigDecimal expectedNet = "COMPRA".equals(row.get("side").asText()) ? expected.add(row.get("commission").decimalValue()) : expected.subtract(row.get("commission").decimalValue());
        if (expected.compareTo(row.get("gross").decimalValue())!=0 || expectedNet.compareTo(row.get("net").decimalValue())!=0) unavailable();
    }

    private String text(JsonNode node) { return node.isTextual() && !node.asText().isBlank() ? node.asText() : null; }
    private UUID publicReference(JsonNode node) {
        if (!node.isTextual() || !node.asText().matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) { unavailable(); }
        return UUID.fromString(node.asText());
    }
    private boolean integralLong(JsonNode node){return node.isIntegralNumber() && node.canConvertToLong() && node.longValue()>=0;}
    private void unavailable() { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"La fuente de reportes devolvió datos incompletos o inconsistentes."); }
    private String serviceToken() { return tokens.service("m11-reportes",900000011L); }
    public record SourceRows(List<Execution> rows,long snapshotId) {}
    private record Classification(String market,String sector) {}
}
