package co.edu.udistrital.acciones.m8notificaciones.unit;

import co.edu.udistrital.acciones.m8notificaciones.infrastructure.publicid.PublicNotificationIds;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicNotificationTextBoundaryTest {
    @Test void mapsOnlyOwnedLegacyLabelsAndPreservesUnicodeAndOpaqueSuffixes() {
        JdbcTemplate sql=mock(JdbcTemplate.class);
        UUID reference=UUID.fromString("019ad37d-5210-7ac1-8d81-fd7b78d4b012");
        when(sql.queryForList("SELECT public_id FROM order_public_reference WHERE user_id=? AND order_id=?",UUID.class,7L,42L))
            .thenReturn(List.of(reference));
        var identifiers=new PublicNotificationIds(sql);
        assertThat(identifiers.text(7,"ORDEN #42; orden 99"))
            .isEqualTo("Orden #"+reference+"; Orden solicitada");
        assertThat(identifiers.text(7,"orden 42-abc; orden 42é; préorden 42"))
            .isEqualTo("orden 42-abc; orden 42é; préorden 42");
        assertThat(identifiers.text(7,"orden 9999999999999999999"))
            .isEqualTo("Orden solicitada");
    }
    @Test void nullAndLongUnresolvableWhitespaceDoNotExposeAnIdentifier() {
        var identifiers=new PublicNotificationIds(mock(JdbcTemplate.class));
        assertThat(identifiers.text(7,null)).isNull();
        String text="orden"+" ".repeat(20000)+"sin referencia";
        assertThat(identifiers.text(7,text)).isEqualTo(text);
    }
}
