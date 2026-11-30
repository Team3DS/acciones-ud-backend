package co.edu.udistrital.acciones.m8notificaciones.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m8notificaciones.application.port.out.AvisosRepositoryPort;
import co.edu.udistrital.acciones.m8notificaciones.application.service.EnlaceRecuperacion;
import co.edu.udistrital.acciones.m8notificaciones.application.service.EventosService;
import co.edu.udistrital.acciones.m8notificaciones.application.service.NotificacionesService;
import co.edu.udistrital.acciones.m8notificaciones.domain.Correo;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.in.EventoDecoder;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

class OperacionCorreoTest {
    @Test
    void segundoOtpDeclaraPropositoDeOperacionYNoSePublicaEnCentro() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var repository = mock(AvisosRepositoryPort.class);
        var notifications = mock(NotificacionesService.class);
        Instant now = Instant.parse("2026-11-27T12:00:00Z");
        var service =
                new EventosService(
                        repository,
                        notifications,
                        Clock.fixed(now, ZoneOffset.UTC),
                        mock(EnlaceRecuperacion.class), mock(co.edu.udistrital.acciones.m8notificaciones.infrastructure.publicid.PublicNotificationIds.class));
        when(repository.registrarEvento(any())).thenReturn(true);
        String type = "m1.operacion.autorizacion.solicitada";
        byte[] body =
                mapper.writeValueAsBytes(
                        Map.of(
                                "eventId",
                                UUID.randomUUID().toString(),
                                "eventType",
                                type,
                                "source",
                                "M1",
                                "occurredAt",
                                now.toString(),
                                "payload",
                                Map.of(
                                        "userId",
                                        7,
                                        "email",
                                        "fixture@example.test",
                                        "code",
                                        "123456",
                                        "expiresAt",
                                        now.plusSeconds(300).toString())));
        service.procesar(new EventoDecoder(mapper).decode(body, type, null));
        ArgumentCaptor<Correo> capture = ArgumentCaptor.forClass(Correo.class);
        verify(notifications)
                .encolar(any(), capture.capture(), isNull(), isNull(), eq(now.plusSeconds(300)));
        assertThat(capture.getValue().subject()).isEqualTo("Autoriza tu operación en Acciones UD");
        assertThat(org.springframework.web.util.HtmlUtils.htmlUnescape(capture.getValue().html()))
                .contains("compra o venta", "no sirve para iniciar sesión", "123456");
        verify(notifications, never())
                .crear(
                        any(),
                        anyLong(),
                        any(),
                        anyString(),
                        anyString(),
                        any(),
                        any(),
                        any(),
                        any());
    }
}
