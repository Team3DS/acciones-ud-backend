package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.service.OrderPreviewService;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.LadoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.TipoOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.VigenciaOrden;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/v1/orders/preview")
public class OrderPreviewController {
    private final OrderPreviewService service;

    public OrderPreviewController(OrderPreviewService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<OrderPreviewService.Preview> preview(@AuthenticationPrincipal AuthenticatedUser caller,
            @Valid @RequestBody Request request) {
        if (caller == null || caller.esSistema() || caller.esAdministrador() || caller.roles().contains("DIRECTIVO")
                || !caller.roles().contains("INVERSIONISTA")) {
            throw new ProteccionOrdenException(403, "INVESTOR_REQUIRED", "La previsualización corresponde al rol inversionista");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(new OrderPreviewService.Command(
                request.ticker(), request.lado(), request.tipo(), request.vigencia(), request.cantidad(),
                request.precioLimite(), request.precioActivacion())));
    }

    public record Request(@NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9.\\-]{0,9}") String ticker,
                          @NotNull LadoOrden lado, @NotNull TipoOrden tipo, @NotNull VigenciaOrden vigencia,
                          @NotNull @Min(1) Integer cantidad,
                          @Positive @Digits(integer = 14, fraction = 4) BigDecimal precioLimite,
                          @Positive @Digits(integer = 14, fraction = 4) BigDecimal precioActivacion) {
        @Override public String toString() { return "OrderPreviewRequest[contenido protegido]"; }
    }
}
