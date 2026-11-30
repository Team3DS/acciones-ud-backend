package co.edu.udistrital.acciones.m5ordenesejecucion.testing;

import co.edu.udistrital.acciones.m5ordenesejecucion.domain.EjecucionOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid.PublicOrderIds;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Aliases for controller unit tests; ownership and SQL are exercised against PostgreSQL separately. */
public final class PublicOrderIdsFixture {
    private PublicOrderIdsFixture() {}

    public static String reference(long id) {
        return String.format("01951c77-2e20-7000-8000-%012x", id);
    }

    public static PublicOrderIds aliases() {
        var ids = mock(PublicOrderIds.class);
        lenient().when(ids.order(anyLong())).thenAnswer(call -> UUID.fromString(reference(call.getArgument(0))));
        lenient().when(ids.ownedOrder(anyString(), anyLong())).thenAnswer(call -> internal(call.getArgument(0)));
        lenient().when(ids.ownedExecution(anyString(), anyLong())).thenAnswer(call -> internal(call.getArgument(0)));
        lenient().when(ids.fill(any())).thenAnswer(call -> {
            EjecucionOrden e = call.getArgument(0);
            return new PublicOrderIds.PublicFill(UUID.fromString(reference(e.getId())),
                    UUID.fromString(reference(e.getOrdenId())), e.getCantidad(), e.getPrecioEjecucion(),
                    e.getComision(), e.getEjecutadaEn(), e.getRegistradaEn());
        });
        lenient().when(ids.event(anyMap())).thenAnswer(call -> call.getArgument(0));
        lenient().when(ids.event(anyString())).thenAnswer(call -> ((String) call.getArgument(0)).getBytes(StandardCharsets.UTF_8));
        return ids;
    }

    private static long internal(String reference) {
        return Long.parseLong(reference.substring(reference.lastIndexOf('-') + 1), 16);
    }
}
