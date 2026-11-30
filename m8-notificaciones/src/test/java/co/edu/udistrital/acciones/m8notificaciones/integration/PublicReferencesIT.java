package co.edu.udistrital.acciones.m8notificaciones.integration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class PublicReferencesIT extends IntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired
    co.edu.udistrital.acciones.m8notificaciones.application.service.NotificacionesService notices;
    private static final String ORDER = "019b0000-0000-7000-8000-000000000042";

    @Test void notificationsKeepStableUuidAndRejectForeignOrNumericReferences() throws Exception {
        events.procesar(event("m5.orden.creada", Map.of("userId",7,"orderId",42,"orderPublicId",ORDER)));
        var result = mvc.perform(get("/api/v1/notifications").header("Authorization",token(7)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].userId").doesNotExist())
                .andExpect(jsonPath("$.content[0].orderId").value(ORDER)).andReturn();
        String id = mapper.readTree(result.getResponse().getContentAsByteArray()).path("content").get(0).path("id").asText();
        assertThat(UUID.fromString(id).version()).isEqualTo(7);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("de la orden 42");
        mvc.perform(get("/api/v1/notifications").header("Authorization",token(7))).andExpect(jsonPath("$.content[0].id").value(id));
        mvc.perform(patch("/api/v1/notifications/"+id+"/read").header("Authorization",token(8))).andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/notifications/1/read").header("Authorization",token(7))).andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/notifications/"+id+"/read").header("Authorization",token(7))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT id FROM notificacion",Long.class)).isEqualTo(1L);
    }

    @Test void alertsExposeUuidAndKeepOwnerChecksForDeletion() throws Exception {
        var result=mvc.perform(post("/api/v1/alerts/price").header("Authorization",token(7)).header("Idempotency-Key","public-alert")
                .contentType(MediaType.APPLICATION_JSON).content("{\"instrumentId\":1,\"condition\":\"SUPERA\",\"targetPrice\":150}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.userId").doesNotExist()).andExpect(jsonPath("$.instrumentId").doesNotExist()).andReturn();
        String id=mapper.readTree(result.getResponse().getContentAsByteArray()).path("id").asText();
        assertThat(UUID.fromString(id).version()).isEqualTo(7);
        assertThat(result.getResponse().getHeader("Location")).endsWith("/"+id);
        mvc.perform(delete("/api/v1/alerts/price/"+id).header("Authorization",token(8))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/alerts/price/"+id).header("Authorization",token(7))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT id FROM alerta_precio",Long.class)).isEqualTo(1L);
    }

    @Test void orderMailUsesPublicReferenceAcrossNewAndLegacyEvents() throws Exception {
        events.procesar(event("m5.orden.creada",Map.of("userId",7,"orderId",42,"orderPublicId",ORDER)));
        deliveries.procesar(1);
        events.procesar(event("m2.fondos.reservados",Map.of("userId",7,"orderId",42)));
        deliveries.procesar(1);
        var sent=HTTP.findAll(postRequestedFor(urlEqualTo("/emails")));
        assertThat(sent).hasSize(2);
        for(var request:sent) {
            var body=mapper.readTree(request.getBody());
            assertThat(body.path("subject").asText()).contains(ORDER).doesNotContain("Orden #42");
            assertThat(body.path("html").asText()).contains(ORDER).doesNotContain("de la orden 42");
        }
        assertThat(jdbc.queryForObject("SELECT orden_id FROM hilo_correo_orden",Long.class)).isEqualTo(42L);
    }

    @Test void conflictingOrderOwnerCannotReplaceMapping() {
        events.procesar(event("m5.orden.creada",Map.of("userId",7,"orderId",42,"orderPublicId",ORDER)));
        assertThatThrownBy(()->events.procesar(event("m5.orden.creada",Map.of("userId",8,"orderId",42,"orderPublicId",ORDER))))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT user_id FROM order_public_reference",Long.class)).isEqualTo(7L);
    }

    @Test void historicalDailyTextAndQueuedMailDoNotDiscloseNumericOrderLabels() throws Exception {
        jdbc.update("INSERT INTO order_public_reference(user_id,order_id,public_id) VALUES(7,42,?::uuid)",ORDER);
        jdbc.update("INSERT INTO preferencia_notificacion(usuario_id,tipo_evento,canal,habilitada) VALUES(7,'REPORTE_DIARIO','APP',true),(7,'REPORTE_DIARIO','CORREO',true)");
        notices.crear(UUID.randomUUID(),7,co.edu.udistrital.acciones.m8notificaciones.domain.TipoAviso.REPORTE_DIARIO,
                "Resumen diario","Orden #42: COMPRA AAPL. Orden #999: VENTA MSFT.",null,null,"fixture@example.test",null);
        var result=mvc.perform(get("/api/v1/notifications").header("Authorization",token(7))).andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getContentAsString()).contains(ORDER,"Orden solicitada").doesNotContain("Orden #42:","Orden #999:");
        deliveries.procesar(1);
        var mail=mapper.readTree(HTTP.findAll(postRequestedFor(urlEqualTo("/emails"))).getFirst().getBody());
        assertThat(mail.path("html").asText()).contains(ORDER,"Orden solicitada").doesNotContain("Orden #42:","Orden #999:");
        assertThat(jdbc.queryForObject("SELECT mensaje FROM notificacion",String.class)).contains("Orden #42:");
    }

    @Test void alreadyAttemptedLegacyPayloadIsNotChangedOrResentAndDoesNotBlockOtherMail() {
        jdbc.update("INSERT INTO order_public_reference(user_id,order_id,public_id) VALUES(7,42,?::uuid)",ORDER);
        notices.crear(UUID.randomUUID(),7,co.edu.udistrital.acciones.m8notificaciones.domain.TipoAviso.CAMBIO_ESTADO_ORDEN,
                "Estado de orden","Orden #42 cambió de estado.",42L,null,"fixture@example.test",null);
        var original=jdbc.queryForObject("SELECT id FROM entrega_correo",UUID.class);
        jdbc.update("UPDATE entrega_correo SET intentos=1,hilo_preparado=true WHERE id=?",original);
        notices.crear(UUID.randomUUID(),7,co.edu.udistrital.acciones.m8notificaciones.domain.TipoAviso.CAMBIO_ESTADO_ORDEN,
                "Otro aviso","Aviso sin referencia interna.",null,null,"fixture@example.test",null);
        assertThat(deliveries.procesar(10)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT estado FROM entrega_correo WHERE id=?",String.class,original)).isEqualTo("FALLIDO");
        assertThat(jdbc.queryForObject("SELECT error_codigo FROM entrega_correo WHERE id=?",String.class,original)).isEqualTo("REFERENCIA_LEGACY_REQUIERE_REVISION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entrega_correo WHERE estado='ENVIADO'",Long.class)).isEqualTo(1L);
        HTTP.verify(1,postRequestedFor(urlEqualTo("/emails")));
    }

    @Test void latePublicMappingCannotChangePreparedSubjectHtmlOrIdempotencyKey() {
        events.procesar(event("m5.orden.creada",Map.of("userId",7,"orderId",42)));
        HTTP.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo("/emails")).willReturn(aResponse().withStatus(503)));
        deliveries.procesar(1);
        jdbc.update("INSERT INTO order_public_reference(user_id,order_id,public_id) VALUES(7,42,?::uuid)",ORDER);
        jdbc.update("UPDATE entrega_correo SET proximo_intento_en=CURRENT_TIMESTAMP WHERE estado='PENDIENTE'");
        HTTP.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo("/emails")).willReturn(aResponse().withHeader("Content-Type","application/json").withBody("{\"id\":\"retry-fixture\"}")));
        deliveries.procesar(1);
        var requests=HTTP.findAll(postRequestedFor(urlEqualTo("/emails")));
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).getBodyAsString()).isEqualTo(requests.get(1).getBodyAsString()).doesNotContain("Orden #42");
        assertThat(requests.get(0).getHeader("Idempotency-Key")).isEqualTo(requests.get(1).getHeader("Idempotency-Key"));
        assertThat(jdbc.queryForObject("SELECT estado FROM entrega_correo",String.class)).isEqualTo("ENVIADO");
    }
}
