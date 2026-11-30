package co.edu.udistrital.acciones.m5ordenesejecucion.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest.OrderTraceController;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.security.AuthenticatedUser;
import co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid.PublicOrderIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.server.ResponseStatusException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;
import java.util.UUID;

@Testcontainers
class OrderTraceIntegrationTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static JdbcTemplate sql;
    private static OrderTraceController controller;
    private static Long order;
    private static String reference;

    @BeforeAll
    static void prepare() {
        var datasource =
                new DriverManagerDataSource(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure()
                .dataSource(datasource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        sql = new JdbcTemplate(datasource);
        var ids = new PublicOrderIds(sql, new ObjectMapper());
        controller = new OrderTraceController(sql, ids);
        order =
                sql.queryForObject(
                        """
insert into orden(usuario_id,accion_id,ticker,tipo_orden,lado_orden,vigencia_orden,estado_orden,
configuracion_comision_id,cantidad,precio_estimado,client_order_id,creada_en,actualizada_en)
values (42,1,'AAPL','MARKET','COMPRA','DIA','EJECUTADA',1,3,100.555,?,now(),now()) returning id
""",
                        Long.class,
                        UUID.randomUUID());
        reference = ids.order(order).toString();
        sql.update(
                """
insert into historial_estado_orden(orden_id,estado_orden,tipo_actor,actor_usuario_id,causa,ocurrido_en)
values (?,'PENDIENTE','USUARIO',42,'Confirmación explícita','2026-11-27T12:00:00Z'),
(?,'EJECUTADA','BROKER',null,'Ejecución confirmada','2026-11-27T12:00:01Z')
""",
                order,
                order);
        sql.update(
                """
insert into ejecucion_orden(orden_id,broker_execution_id,cantidad,precio_ejecucion,comision,ejecutada_en,registrada_en)
values (?,'trace-1',1,100.555,0.20,now(),now()),(?,'trace-2',2,100.555,0.40,now(),now())
""",
                order,
                order);
    }

    @Test
    void traceUsesRecordedActorsAndChronology() {
        var response =
                controller.timeline(reference, new AuthenticatedUser(42L, Set.of("INVERSIONISTA")));
        assertThat(response.getBody()).hasSize(2);
        assertThat(response.getBody().getFirst().state()).isEqualTo("PENDIENTE");
        assertThat(response.getBody().getFirst().id().version()).isEqualTo(7);
        assertThat(response.getBody().getLast().actorType()).isEqualTo("BROKER");
        assertThat(response.getBody().getLast().cause()).isEqualTo("Ejecución confirmada");
    }

    @Test
    void unrelatedUserAndSystemCannotReadTraceOrCosts() {
        assertThatThrownBy(() -> controller.timeline(reference, new AuthenticatedUser(43L, Set.of("INVERSIONISTA"))))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> controller.costs(reference, new AuthenticatedUser(900000011L, Set.of("SISTEMA"))))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> controller.timeline("1", new AuthenticatedUser(42L, Set.of("INVERSIONISTA"))))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void costsUseHistoricalRateAndRoundEachExecutionCashAmount() {
        var costs =
                controller
                        .costs(reference, new AuthenticatedUser(42L, Set.of("INVERSIONISTA")))
                        .getBody();
        assertThat(costs.rate()).isEqualByComparingTo("0.0020");
        assertThat(costs.estimatedGross()).isEqualByComparingTo("301.67");
        assertThat(costs.estimatedCommission()).isEqualByComparingTo("0.60");
        assertThat(costs.estimatedTotal()).isEqualByComparingTo("302.27");
        assertThat(costs.executedGross()).isEqualByComparingTo("301.67");
        assertThat(costs.executedCommission()).isEqualByComparingTo("0.60");
        assertThat(costs.executedTotal()).isEqualByComparingTo("302.27");
        assertThat(costs.currency()).isEqualTo("USD");
        assertThat(costs.requestedQuantity()).isEqualTo(3);
        assertThat(costs.executedQuantity()).isEqualTo(3);
    }

    @Test
    void eventEnrichmentKeepsStableEventAndInternalReservationIdentities() {
        var ids = new PublicOrderIds(sql, new ObjectMapper());
        UUID event = UUID.randomUUID();
        var original = co.edu.udistrital.acciones.m5ordenesejecucion.application.service.EventosOrden.sobre(event,
                "m5.orden.creada", order, java.util.Map.of("orderId",order.toString(),"userId",42));
        var enriched = ids.event(original);
        assertThat(enriched.get("eventId")).isEqualTo(event.toString());
        assertThat(enriched.get("aggregateId")).isEqualTo(order.toString());
        var payload = (java.util.Map<?,?>) enriched.get("payload");
        assertThat(payload.get("orderId")).isEqualTo(order.toString());
        assertThat(payload.get("userId")).isEqualTo(42);
        assertThat(payload.get("orderPublicId")).isEqualTo(reference);
        assertThat(ids.event(original)).isEqualTo(enriched);
        assertThat(((java.util.Map<?,?>)original.get("payload")).containsKey("orderPublicId")).isFalse();
        assertThat(sql.queryForObject("SELECT cantidad FROM orden WHERE id=?",Integer.class,order)).isEqualTo(3);
    }

    @Test
    void serializedOutboxEnrichmentPreservesExactDecimalsAndClientIdentity() throws Exception {
        var sharedMapper = new ObjectMapper();
        var ids = new PublicOrderIds(sql, sharedMapper);
        UUID event = UUID.randomUUID(), client = UUID.randomUUID();
        String serialized = """
                {"eventId":"%s","eventType":"m5.orden.ejecutada","aggregateId":"%s","payload":
                {"orderId":"%s","userId":42,"clientOrderId":"%s","price":1234567890123.456789,"commission":0.000000000000000123}}
                """.formatted(event, order, order, client);
        var exactMapper = new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        var enriched = exactMapper.readTree(ids.event(serialized));
        assertThat(enriched.path("payload").path("price").decimalValue()).isEqualByComparingTo("1234567890123.456789");
        assertThat(enriched.path("payload").path("commission").decimalValue()).isEqualByComparingTo("0.000000000000000123");
        assertThat(enriched.path("eventId").asText()).isEqualTo(event.toString());
        assertThat(enriched.path("aggregateId").asText()).isEqualTo(order.toString());
        assertThat(enriched.path("payload").path("clientOrderId").asText()).isEqualTo(client.toString());
        assertThat(enriched.path("payload").path("orderPublicId").asText()).isEqualTo(reference);
        assertThat(sharedMapper.isEnabled(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)).isFalse();
    }

    @Test
    void realHttpTraceUsesUuidAndPreserves404ForForeignAndNumericReferences() throws Exception {
        var http = http(controller);
        http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/orders/"+reference+"/timeline")
                .header("X-Test-Owner","42"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].id").isString())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].actorUserId").doesNotExist());
        for(String path:java.util.List.of(reference,"1","not-a-reference","019b0000-0000-7000-8000-999999999999")) {
            http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/orders/"+path+"/timeline")
                    .header("X-Test-Owner","43"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        }
    }

    @Test
    void cancelErrorCannotRevealResolvedPrimaryKey() throws Exception {
        var cancel = org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CancelarOrdenUseCase.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("La orden "+order+" no se puede cancelar"))
                .when(cancel).ejecutar(order,42L,null);
        var orders = new co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest.OrdenController(
                org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase.class),
                org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ConsultarOrdenUseCase.class), cancel,
                org.mockito.Mockito.mock(co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ConfirmarEncolamientoUseCase.class),
                new PublicOrderIds(sql,new ObjectMapper()));
        var response = http(orders).perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/"+reference+"/cancel")
                .header("X-Test-Owner","42"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict()).andReturn();
        assertThat(response.getResponse().getContentAsString()).contains("orden indicada").doesNotContain("orden "+order+" ");
        org.mockito.Mockito.verify(cancel).ejecutar(order,42L,null);
    }

    @Test
    void executionSummaryDoesNotSerializeInternalUserKey() throws Exception {
        var summary = new co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.ConsultarEjecucionesUseCase.ResumenEjecucionesResponse(
                42L,null,null,java.math.BigDecimal.TEN,java.math.BigDecimal.ONE,java.math.BigDecimal.ONE,0);
        var json = new ObjectMapper().valueToTree(summary);
        assertThat(json.has("usuarioId")).isFalse();
        assertThat(json.path("gananciaBrutaRealizada").decimalValue()).isEqualByComparingTo("10");
    }

    private org.springframework.test.web.servlet.MockMvc http(Object handler) {
        return org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(handler)
                .setControllerAdvice(new co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config.GlobalExceptionHandler())
                .setCustomArgumentResolvers(new org.springframework.web.method.support.HandlerMethodArgumentResolver() {
                    public boolean supportsParameter(org.springframework.core.MethodParameter parameter) {
                        return parameter.getParameterType()==AuthenticatedUser.class;
                    }
                    public Object resolveArgument(org.springframework.core.MethodParameter parameter,org.springframework.web.method.support.ModelAndViewContainer container,
                            org.springframework.web.context.request.NativeWebRequest request,org.springframework.web.bind.support.WebDataBinderFactory factory) {
                        return new AuthenticatedUser(Long.valueOf(request.getHeader("X-Test-Owner")),Set.of("INVERSIONISTA"));
                    }
                }).build();
    }
}
