package co.edu.udistrital.acciones.m2cuentasfondos.integration;

import co.edu.udistrital.acciones.m2cuentasfondos.support.TokenTestFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SeguridadIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void actuatorEsPublico() {
        ResponseEntity<Map> respuesta = rest.getForEntity("/actuator/health", Map.class);

        assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void sinTokenResponde401EnProblemDetail() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Correlation-ID", "trace-401");

        ResponseEntity<String> respuesta = rest.exchange(
                "/api/v1/accounts/1/balance", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(respuesta.getHeaders().getContentType())
                .isNotNull()
                .matches(tipo -> tipo.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(respuesta.getBody())
                .contains("\"status\":401")
                .contains("\"traceId\":\"trace-401\"")
                .contains("\"path\":\"/api/v1/accounts/1/balance\"");
    }

    @Test
    void conTokenValidoEnUnaRutaInexistenteResponde404EnProblemDetail() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TokenTestFactory.token(1, "INVERSIONISTA"));

        ResponseEntity<String> respuesta = rest.exchange(
                "/api/v1/ruta-inexistente", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(respuesta.getHeaders().getContentType())
                .isNotNull()
                .matches(tipo -> tipo.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(respuesta.getBody())
                .contains("\"status\":404")
                .contains("\"path\":\"/api/v1/ruta-inexistente\"");
    }

    @Test
    void unServicioDeSistemaNoPuedeAcreditarseFondos() {
        HttpHeaders headers = cabecerasJson();
        headers.setBearerAuth(TokenTestFactory.token(9173, "SISTEMA"));
        headers.set("Idempotency-Key", "deposito-sistema-9173");

        ResponseEntity<String> respuesta = rest.postForEntity(
                "/api/v1/funds/deposits", new HttpEntity<>(
                        Map.of("userId", 9173, "amount", new BigDecimal("100.00")), headers), String.class);

        assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(respuesta.getBody()).contains("\"status\":403");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cuenta where user_id = 9173", Long.class)).isZero();
    }

    @Test
    void unDepositoSinTokenResponde401SinCrearCuenta() throws Exception {
        // HttpURLConnection (TestRestTemplate) no permite leer un 401 de POST en modo
        // streaming; el cliente JDK evita ese reintento automático de autenticación.
        HttpRequest peticion = HttpRequest.newBuilder(
                        URI.create(rest.getRootUri() + "/api/v1/funds/deposits"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Idempotency-Key", "deposito-anonimo-9174")
                .POST(HttpRequest.BodyPublishers.ofString("{\"userId\":9174,\"amount\":100.00}"))
                .build();
        HttpResponse<String> respuesta = HttpClient.newHttpClient()
                .send(peticion, HttpResponse.BodyHandlers.ofString());

        assertThat(respuesta.statusCode()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(respuesta.body()).contains("\"status\":401");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cuenta where user_id = 9174", Long.class)).isZero();
    }

    @Test
    void unInversionistaNoPuedeDepositarEnCuentaAjenaNiReutilizarSuClave() {
        long propietario = 9175L;
        HttpHeaders dueno = cabecerasJson();
        dueno.setBearerAuth(TokenTestFactory.token(propietario, "INVERSIONISTA"));
        dueno.set("Idempotency-Key", "deposito-propio-9175");
        Map<String, Object> deposito = Map.of("userId", propietario, "amount", new BigDecimal("100.00"));
        ResponseEntity<Map> inicial = rest.postForEntity("/api/v1/funds/deposits",
                new HttpEntity<>(deposito, dueno), Map.class);
        assertThat(inicial.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        HttpHeaders ajeno = cabecerasJson();
        ajeno.setBearerAuth(TokenTestFactory.token(9176, "INVERSIONISTA"));
        for (String clave : new String[]{"deposito-ajeno-9176", "deposito-propio-9175"}) {
            ajeno.set("Idempotency-Key", clave);
            ResponseEntity<String> respuesta = rest.postForEntity("/api/v1/funds/deposits",
                    new HttpEntity<>(deposito, ajeno), String.class);
            assertThat(respuesta.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(respuesta.getBody()).contains("\"status\":403");
        }

        assertThat(jdbcTemplate.queryForObject(
                "select saldo_disponible from cuenta where user_id = ?", BigDecimal.class, propietario))
                .isEqualByComparingTo("100.00");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from movimiento where cuenta_id = (select id from cuenta where user_id = ?)",
                Long.class, propietario)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from movimiento where idempotency_key = 'DEP:deposito-ajeno-9176'",
                Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cuenta where user_id = 9176", Long.class)).isZero();
    }

    private HttpHeaders cabecerasJson() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
