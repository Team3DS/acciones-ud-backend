package co.edu.udistrital.acciones.m8notificaciones.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

import static org.assertj.core.api.Assertions.*;

import co.edu.udistrital.acciones.m8notificaciones.application.service.DailyOperationsService;
import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.*;
import java.util.concurrent.Executors;

class DailyOperationsIT extends IntegrationSupport {
    @Autowired DailyOperationsService daily;
    private final LocalDate date = LocalDate.now(ZoneId.of("America/Bogota")).minusDays(1);

    @Test
    void dailySummaryRequiresOptInAndNeverSendsEmptyDayMail() {
        source(validSummary());
        daily.generate(date);
        assertThat(count("reporte_diario")).isZero();
        assertThat(count("entrega_correo")).isZero();
        optIn();
        source("{\"content\":[],\"hasMore\":false,\"nextAfterUserId\":0}");
        daily.generate(date);
        assertThat(count("entrega_correo")).isZero();
    }

    @Test
    void duplicateDailyRunsCreateOneNoticeAndOneConfirmedEmail() {
        source(validSummary());
        optIn();
        daily.generate(date);
        daily.generate(date);
        assertThat(count("reporte_diario")).isEqualTo(1);
        assertThat(count("notificacion")).isEqualTo(1);
        assertThat(count("entrega_correo")).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select correo_enviado_en is null from notificacion",
                                Boolean.class))
                .isTrue();
        assertThat(deliveries.procesar(10)).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select correo_enviado_en is not null from notificacion",
                                Boolean.class))
                .isTrue();
        HTTP.verify(
                1,
                postRequestedFor(urlEqualTo("/emails"))
                        .withRequestBody(containing("Operaciones del " + date))
                        .withRequestBody(containing("AAPL"))
                        .withRequestBody(containing("019b0000-0000-7000-8000-000000000005")));
    }

    @Test
    void concurrentRunsKeepSingleDailyDelivery() throws Exception {
        source(validSummary());
        optIn();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> daily.generate(date));
            var second = executor.submit(() -> daily.generate(date));
            first.get();
            second.get();
        }
        assertThat(count("reporte_diario")).isEqualTo(1);
        assertThat(count("entrega_correo")).isEqualTo(1);
    }

    @Test
    void incompleteOrUnavailableSourceDoesNotInventZeroAndCanRecover() {
        optIn();
        HTTP.stubFor(
                get(urlPathEqualTo("/internal/reports/daily"))
                        .willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        assertThat(count("reporte_diario")).isZero();
        source(validSummary().replace("\"commissions\":2.00,", ""));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        assertThat(count("entrega_correo")).isZero();
        source(validSummary());
        daily.generate(date);
        assertThat(count("entrega_correo")).isEqualTo(1);
    }

    @Test
    void fractionalIdentityOrQuantityNeverRoutesSummaryToAnotherUser() {
        optIn();
        source(validSummary().replace("\"userId\":42", "\"userId\":42.5"));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        source(validSummary().replace("\"quantity\":1", "\"quantity\":1.5"));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        assertThat(count("entrega_correo")).isZero();
    }

    @Test
    void mismatchingFinancialTotalsNeverProduceAnEmail() {
        optIn();
        source(validSummary().replace("\"gross\":100.00", "\"gross\":99.00"));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        source(validSummary().replace("\"commissions\":2.00", "\"commissions\":3.00"));
        assertThatThrownBy(() -> daily.generate(date)).isInstanceOf(AvisoException.class);
        assertThat(count("entrega_correo")).isZero();
    }

    @Test
    void fractionalExecutionPriceUsesSameCentRoundingAsM5() {
        optIn();
        source(
                validSummary()
                        .replace("\"gross\":100.00", "\"gross\":100.13")
                        .replace("\"price\":100.00", "\"price\":100.125"));
        daily.generate(date);
        assertThat(count("entrega_correo")).isEqualTo(1);
    }

    @Test
    void legacyDailyEntryNeverPublishesItsNumericOrderKey() {
        optIn();
        source(validSummary().replace("\"orderPublicId\":\"019b0000-0000-7000-8000-000000000005\",", ""));
        daily.generate(date);
        assertThat(jdbc.queryForObject("SELECT mensaje FROM notificacion",String.class)).contains("Orden solicitada").doesNotContain("Orden #5");
        deliveries.procesar(1);
        HTTP.verify(1,postRequestedFor(urlEqualTo("/emails")).withRequestBody(containing("Orden solicitada")).withRequestBody(notContaining("Orden #5")));
    }

    @Test
    void malformedPublicReferenceDoesNotCreateDailyDelivery() {
        optIn();
        source(validSummary().replace("019b0000-0000-7000-8000-000000000005","not-a-public-reference"));
        assertThatThrownBy(()->daily.generate(date)).isInstanceOf(AvisoException.class);
        assertThat(count("entrega_correo")).isZero();
    }

    private void optIn() {
        jdbc.update(
                "insert into preferencia_notificacion(usuario_id,tipo_evento,canal,habilitada)"
                        + " values (42,'REPORTE_DIARIO','CORREO',true)");
    }

    private void source(String json) {
        HTTP.stubFor(
                get(urlPathEqualTo("/internal/reports/daily"))
                        .withQueryParam("date", equalTo(date.toString()))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(json)));
    }

    private String validSummary() {
        return """
{"content":[{"userId":42,"date":"%s","currency":"USD","operations":1,"gross":100.00,
"commissions":2.00,"entries":[{"orderId":5,"orderPublicId":"019b0000-0000-7000-8000-000000000005","symbol":"AAPL","side":"COMPRA","quantity":1,
"price":100.00,"commission":2.00}]}],"nextAfterUserId":42,"hasMore":false}
"""
                .formatted(date);
    }
}
