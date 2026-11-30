package co.edu.udistrital.acciones.m2cuentasfondos.unit;

import co.edu.udistrital.acciones.m2cuentasfondos.application.dto.MovimientoResponse;
import co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.ConsultarSaldoUseCase;
import co.edu.udistrital.acciones.m2cuentasfondos.application.usecase.ListarMovimientosUseCase;
import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.adapter.in.rest.CuentasController;
import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.publicid.PublicAccountIds;
import co.edu.udistrital.acciones.m2cuentasfondos.infrastructure.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicMovementTextBoundaryTest {
    @Test void generatedLedgerDescriptionsUseUnicodeBoundariesAndKeepPersonalNotes() {
        var listing=mock(ListarMovimientosUseCase.class);
        var identifiers=mock(PublicAccountIds.class);
        var controller=new CuentasController(mock(ConsultarSaldoUseCase.class),listing,identifiers);
        var generated=new MovimientoResponse(1L,"RESERVA",BigDecimal.ONE,BigDecimal.TEN,"1",
            "EJECUCIÓN 42; orden # 99; orden 42é; orden 42-abc",Instant.EPOCH);
        var personal=new MovimientoResponse(2L,"DEPOSITO",BigDecimal.ONE,BigDecimal.TEN,"2","orden 42",Instant.EPOCH);
        when(listing.ejecutar(eq(7L),any(),any(),any())).thenReturn(new PageImpl<>(List.of(generated,personal)));
        when(identifiers.movementIds(anyCollection())).thenReturn(Map.of(1L,"public-one",2L,"public-two"));
        var page=controller.movimientos(null,null,null,null,Pageable.unpaged(),new AuthenticatedUser(7L,Set.of("INVERSIONISTA")));
        assertThat(page.getContent().get(0).description()).isEqualTo("EJECUCIÓN solicitada; orden solicitada; orden 42é; orden 42-abc");
        assertThat(page.getContent().get(1).description()).isEqualTo("orden 42");
        assertThat(page.getContent().get(0).amount()).isEqualByComparingTo(BigDecimal.ONE);
    }
}
