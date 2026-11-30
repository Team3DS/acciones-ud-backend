package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class RestPoliticaOrdenClientTest {
    @Test
    void m1YM9NoDisponiblesBloqueanCon503SinInventarPreferencias() {
        for (String target : new String[] {"identity", "profile"}) {
            RestTemplate http = new RestTemplate();
            var server = MockRestServiceServer.bindTo(http).build();
            var client =
                    new RestPoliticaOrdenClient(http, "http://m1.fixture", "http://m9.fixture");
            server.expect(
                            requestTo(
                                    target.equals("identity")
                                            ? "http://m1.fixture/internal/users/7/trading-status"
                                            : "http://m9.fixture/internal/profile/7/preferences"))
                    .andRespond(withServiceUnavailable());
            assertThatThrownBy(
                            () -> {
                                if (target.equals("identity")) client.comprobarEstado(7);
                                else client.preferencias(7);
                            })
                    .isInstanceOf(ProteccionOrdenException.class)
                    .satisfies(
                            error ->
                                    assertThat(((ProteccionOrdenException) error).status())
                                            .isEqualTo(503));
            server.verify();
        }
    }

    @Test
    void noAceptaCupoInvalidoNiPerfilDeOtroUsuario() {
        for (String json :
                new String[] {
                    "{\"userId\":8,\"dailyOrderLimit\":null,\"secondOtpThreshold\":null}",
                    "{\"userId\":7,\"dailyOrderLimit\":0,\"secondOtpThreshold\":null}",
                    "{\"userId\":7,\"dailyOrderLimit\":null,\"secondOtpThreshold\":-1}"
                }) {
            RestTemplate http = new RestTemplate();
            var server = MockRestServiceServer.bindTo(http).build();
            server.expect(requestTo("http://m9.fixture/internal/profile/7/preferences"))
                    .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
            assertThatThrownBy(
                            () ->
                                    new RestPoliticaOrdenClient(
                                                    http, "http://m1.fixture", "http://m9.fixture")
                                            .preferencias(7))
                    .isInstanceOf(ProteccionOrdenException.class);
        }
    }
}
