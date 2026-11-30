package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;

import org.junit.jupiter.api.*;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class RestValidacionInstrumentoClientTest {
    RestValidacionInstrumentoClient client;
    MockRestServiceServer server;

    @BeforeEach
    void setup() {
        var http = new RestTemplate();
        server = MockRestServiceServer.bindTo(http).build();
        client = new RestValidacionInstrumentoClient(http, "http://catalog.test");
    }

    @Test
    void resolvesCanonicalIdAndActualMarketFromM3() {
        server.expect(requestTo("http://catalog.test/api/v1/instruments/AAPL/validation"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(valid("8"), MediaType.APPLICATION_JSON));
        var instrument = client.validar("aapl");
        assertThat(instrument.id()).isEqualTo(8);
        assertThat(instrument.market()).isEqualTo("NASDAQ");
        server.verify();
    }

    @Test
    void temporalRestrictionIsARealTradingRejection() {
        server.expect(anything())
                .andRespond(
                        withSuccess(
                                "{\"symbol\":\"AAPL\",\"valid\":false,\"reason\":\"RESTRICCION_TEMPORAL\",\"instrument\":null}",
                                MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.validar("AAPL"))
                .isInstanceOfSatisfying(
                        ProteccionOrdenException.class,
                        ex -> {
                            assertThat(ex.status()).isEqualTo(422);
                            assertThat(ex.code()).isEqualTo("INSTRUMENT_RESTRICCION_TEMPORAL");
                        });
    }

    @Test
    void disabledMarketCannotBeSubmittedToBroker() {
        server.expect(anything())
                .andRespond(
                        withSuccess(
                                "{\"symbol\":\"AAPL\",\"valid\":false,\"reason\":\"MERCADO_DESHABILITADO\"}",
                                MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.validar("AAPL"))
                .isInstanceOfSatisfying(
                        ProteccionOrdenException.class,
                        ex -> assertThat(ex.code()).isEqualTo("INSTRUMENT_MERCADO_DESHABILITADO"));
    }

    @Test
    void fractionalIdentityAndIncompleteSourceFailClosed() {
        server.expect(anything()).andRespond(withSuccess(valid("8.5"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.validar("AAPL"))
                .isInstanceOfSatisfying(
                        ProteccionOrdenException.class,
                        ex -> assertThat(ex.status()).isEqualTo(503));
    }

    @Test
    void unavailableCatalogDoesNotCreateDefaultInstrument() {
        server.expect(anything()).andRespond(withServerError());
        assertThatThrownBy(() -> client.validar("AAPL"))
                .isInstanceOfSatisfying(
                        ProteccionOrdenException.class,
                        ex -> assertThat(ex.status()).isEqualTo(503));
    }

    private String valid(String id) {
        return "{\"symbol\":\"AAPL\",\"valid\":true,\"reason\":\"HABILITADO\",\"instrument\":{\"id\":"
                + id
                + ",\"symbol\":\"AAPL\",\"enabled\":true,\"state\":\"ACTIVO\",\"market\":{\"code\":\"NASDAQ\",\"enabled\":true}}}";
    }
}
