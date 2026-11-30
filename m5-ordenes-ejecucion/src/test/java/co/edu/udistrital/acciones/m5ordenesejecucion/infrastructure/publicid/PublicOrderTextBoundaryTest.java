package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;

class PublicOrderTextBoundaryTest {
    @Test void redactsUnicodeCaseAndBothLegacySeparatorsWithoutChangingOpaqueReferences() {
        assertThat(PublicOrderIds.publicText("EJECUCIÓN 42 rechazada; orden # 99; reserva: 18"))
            .isEqualTo("EJECUCIÓN indicada rechazada; orden indicada; reserva indicada");
        assertThat(PublicOrderIds.publicText("orden 42-abc; orden 42é; préorden 42"))
            .isEqualTo("orden 42-abc; orden 42é; préorden 42");
        assertThat(PublicOrderIds.publicText("orden no encontrada 88; reserva de posición # 12"))
            .isEqualTo("orden indicada; reserva indicada");
    }
    @Test void absentAndLongNonMatchingInputRemainSafeAndUnchanged() {
        assertThat(PublicOrderIds.publicText(null)).isNull();
        String text="orden"+" ".repeat(20000)+"sin referencia";
        assertThat(PublicOrderIds.publicText(text)).isEqualTo(text);
    }
    @Test void serializedOutboxPreservesMoneyAndCorrelationWhileAddingPublicReference() throws Exception {
        var sql=mock(JdbcTemplate.class);
        var json=new ObjectMapper();
        var id=UUID.fromString("019ad37d-5210-7ac1-8d81-fd7b78d4b012");
        when(sql.queryForObject("SELECT public_id FROM orden WHERE id=?",UUID.class,12L)).thenReturn(id);
        var identifiers=new PublicOrderIds(sql,json);
        byte[] result=identifiers.event("{\"eventId\":\"same-event\",\"correlationId\":\"same-correlation\",\"payload\":{\"orderId\":12,\"amount\":1.230000001}}");
        var body=json.readerFor(Map.class).with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).<Map<String,Object>>readValue(result);
        assertThat(body).containsEntry("eventId","same-event").containsEntry("correlationId","same-correlation");
        @SuppressWarnings("unchecked")
        var payload=(Map<String,Object>)body.get("payload");
        assertThat(payload).containsEntry("orderId",12).containsEntry("orderPublicId",id.toString());
        assertThat((BigDecimal)payload.get("amount")).isEqualByComparingTo("1.230000001");
    }
    @Test void unrelatedEnvelopesRemainUnmodifiedAndInvalidJsonIsRejected() {
        var identifiers=new PublicOrderIds(mock(JdbcTemplate.class),new ObjectMapper());
        Map<String,Object> raw=Map.of("payload","unrelated-event");
        Map<String,Object> withoutOrder=Map.of("payload",Map.of("amount",42));
        assertThat(identifiers.event(raw)).isSameAs(raw);
        assertThat(identifiers.event(withoutOrder)).isSameAs(withoutOrder);
        assertThatThrownBy(()->identifiers.event("{invalid-json"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Evento de orden inválido");
    }
}
