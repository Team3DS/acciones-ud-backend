package co.edu.udistrital.acciones.m6portafolio.integration;

import static org.assertj.core.api.Assertions.assertThat;

import co.edu.udistrital.acciones.m6portafolio.support.TokenTestFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

class M6CoordinacionSeguraIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicLong SECUENCIA = new AtomicLong(88000);
    private long userId;
    private long orderId;
    private long reservaId;
    private String coordinador;

    @BeforeEach
    void crearRespaldoReal() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        userId = SECUENCIA.incrementAndGet();
        orderId = userId * 10;
        coordinador = TokenTestFactory.coordinador(userId);
        assertThat(
                        enviar(
                                        "/api/v1/positions/updates",
                                        coordinador,
                                        ejecucion("BUY", "10", "initial"))
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> reserva =
                enviar("/api/v1/positions/reservations", coordinador, solicitudReserva());
        assertThat(reserva.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        reservaId = ((Number) reserva.getBody().get("reservationId")).longValue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"updates", "reservations", "release"})
    void unTokenHumanoM1NoPuedeFabricarNiLiberarRespaldo(String operacion) {
        String humano = TokenTestFactory.conEmisor(userId, "m1-identidad", "INVERSIONISTA");
        assertThat(mutacion(operacion, humano).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        comprobarRespaldo();
    }

    @Test
    void unTokenSinEmisorTampocoAutorizaMutaciones() {
        for (String operacion : new String[] {"updates", "reservations", "release"}) {
            assertThat(mutacion(operacion, TokenTestFactory.token(userId, "INVERSIONISTA")).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
        comprobarRespaldo();
    }

    @ParameterizedTest
    @ValueSource(strings = {"updates", "reservations", "release"})
    void unTokenM5DeOtroPropietarioNoPuedeMutar(String operacion) {
        assertThat(
                        mutacion(operacion, TokenTestFactory.coordinador(userId + 100000))
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        comprobarRespaldo();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"m1-identidad", "m6-portafolio", "m11-reportes", "m5-ordenes-ejecucion"})
    void ningunTokenSistemaPuedeSuplantarAlPropietario(String issuer) {
        String sistema = TokenTestFactory.conEmisor(900000005, issuer, "SISTEMA");
        for (String operacion : new String[] {"updates", "reservations", "release"}) {
            assertThat(mutacion(operacion, sistema).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
        comprobarRespaldo();
    }

    @ParameterizedTest
    @ValueSource(strings = {"updates", "reservations", "release"})
    void unaFirmaAjenaOExpiradaNoSuperaLaAutenticacion(String operacion) {
        assertThat(mutacion(operacion, TokenTestFactory.firmaAjena(userId)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(mutacion(operacion, TokenTestFactory.expirado(userId)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        comprobarRespaldo();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "%75pdates",
                "%72eservations",
                "reservations/{id}/%72elease",
                "updates;attempt=1",
                "reservations;attempt=1",
                "reservations/{id}/release;attempt=1"
            })
    void laCodificacionDeRutaNoEludeLaCoordinacion(String sufijo) {
        String ruta = "/api/v1/positions/" + sufijo.replace("{id}", String.valueOf(reservaId));
        Object cuerpo =
                sufijo.contains("pdates")
                        ? ejecucion("BUY", "99", "injected")
                        : sufijo.contains("elease")
                                ? Map.of("reason", "injected")
                                : solicitudReserva();
        String humano = TokenTestFactory.conEmisor(userId, "m1-identidad", "INVERSIONISTA");
        ResponseEntity<Map> respuesta =
                rest.exchange(
                        URI.create(rest.getRootUri() + ruta),
                        HttpMethod.POST,
                        new HttpEntity<>(cuerpo, cabeceras(humano)),
                        Map.class);
        assertThat(respuesta.getStatusCode()).isIn(HttpStatus.BAD_REQUEST, HttpStatus.FORBIDDEN);
        comprobarRespaldo();
    }

    @Test
    void elPropietarioM1YReportesM11ConservanSusLecturas() {
        for (var request : java.util.List.of(
                java.util.Map.entry("/api/v1/positions/me/AAPL",TokenTestFactory.conEmisor(userId,"m1-identidad","INVERSIONISTA")),
                java.util.Map.entry("/api/v1/positions/"+userId+"/AAPL",TokenTestFactory.conEmisor(900000011,"m11-reportes","SISTEMA")))) {
            ResponseEntity<Map> respuesta =
                    rest.exchange(
                            request.getKey(),
                            HttpMethod.GET,
                            new HttpEntity<>(cabeceras(request.getValue())),
                            Map.class);
            assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(((Number) respuesta.getBody().get("reservedQuantity")).intValue())
                    .isEqualTo(4);
            if(request.getKey().contains("/me/")) assertThat(respuesta.getBody()).doesNotContainKey("userId");
        }
    }

    @Test
    void laReservaActivaSeRepitePeroLaLiberadaNoResucita() {
        ResponseEntity<Map> repetida =
                enviar("/api/v1/positions/reservations", coordinador, solicitudReserva());
        assertThat(repetida.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(((Number) repetida.getBody().get("reservationId")).longValue())
                .isEqualTo(reservaId);
        assertThat(mutacion("release", coordinador).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(
                        enviar("/api/v1/positions/reservations", coordinador, solicitudReserva())
                                .getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(cantidadReservada()).isZero();
    }

    @Test
    void laReservaConsumidaTampocoRespaldaUnaRepeticionDeCreacion() {
        assertThat(
                        enviar(
                                        "/api/v1/positions/updates",
                                        coordinador,
                                        ejecucion("SELL", "4", "sold"))
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        enviar("/api/v1/positions/reservations", coordinador, solicitudReserva())
                                .getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(cantidadReservada()).isZero();
    }

    @Test
    void unaReservaParcialNoSeConfundeConRespaldoCompleto() {
        assertThat(enviar("/api/v1/positions/updates", coordinador, ejecucion("SELL", "1", "partial"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(enviar("/api/v1/positions/reservations", coordinador, solicitudReserva()).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(cantidadReservada()).isEqualTo(3);
    }

    private ResponseEntity<Map> mutacion(String operacion, String token) {
        return switch (operacion) {
            case "updates" ->
                    enviar("/api/v1/positions/updates", token, ejecucion("BUY", "99", "injected"));
            case "reservations" ->
                    enviar("/api/v1/positions/reservations", token, solicitudReserva());
            case "release" ->
                    enviar(
                            "/api/v1/positions/reservations/" + reservaId + "/release",
                            token,
                            Map.of("reason", "cancelada"));
            default -> throw new IllegalArgumentException(operacion);
        };
    }

    private Map<String, Object> ejecucion(String lado, String cantidad, String sufijo) {
        return Map.of(
                "orderId",
                String.valueOf(orderId),
                "executionId",
                userId + "-" + sufijo,
                "userId",
                userId,
                "symbol",
                "AAPL",
                "side",
                lado,
                "quantity",
                cantidad,
                "price",
                "100.00",
                "executedAt",
                Instant.now().toString());
    }

    private Map<String, Object> solicitudReserva() {
        return Map.of(
                "orderId",
                String.valueOf(orderId),
                "userId",
                userId,
                "symbol",
                "AAPL",
                "quantity",
                "4",
                "idempotencyKey",
                "security-" + userId);
    }

    private ResponseEntity<Map> enviar(String ruta, String token, Object cuerpo) {
        return rest.exchange(
                ruta, HttpMethod.POST, new HttpEntity<>(cuerpo, cabeceras(token)), Map.class);
    }

    private void comprobarRespaldo() {
        ResponseEntity<Map> posicion =
                rest.exchange(
                        "/api/v1/positions/" + userId + "/AAPL",
                        HttpMethod.GET,
                        new HttpEntity<>(cabeceras(coordinador)),
                        Map.class);
        assertThat(posicion.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) posicion.getBody().get("quantity")).intValue()).isEqualTo(10);
        assertThat(((Number) posicion.getBody().get("reservedQuantity")).intValue()).isEqualTo(4);
    }

    private int cantidadReservada() {
        ResponseEntity<Map> posicion =
                rest.exchange(
                        "/api/v1/positions/" + userId + "/AAPL",
                        HttpMethod.GET,
                        new HttpEntity<>(cabeceras(coordinador)),
                        Map.class);
        assertThat(posicion.getStatusCode()).isEqualTo(HttpStatus.OK);
        return ((Number) posicion.getBody().get("reservedQuantity")).intValue();
    }

    private static HttpHeaders cabeceras(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
