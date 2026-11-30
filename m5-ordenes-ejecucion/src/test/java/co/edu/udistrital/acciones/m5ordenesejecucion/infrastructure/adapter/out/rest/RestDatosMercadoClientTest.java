package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.out.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.DatosMercadoNoDisponiblesException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;

@ExtendWith(MockitoExtension.class)
class RestDatosMercadoClientTest {

    @Mock RestTemplate restTemplate;

    private RestDatosMercadoClient client;

    @BeforeEach
    void setUp() {
        client = new RestDatosMercadoClient(restTemplate, "http://m4-datos-mercado:8084");
    }

    @Test
    void esMercadoAbierto_retornaTrueCuandoEstadoAbierto() {
        Map<String, Object> response = Map.of("estado", "ABIERTO");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        boolean result = client.esMercadoAbierto("NYSE");

        assertTrue(result);
        verify(restTemplate)
                .getForObject(
                        eq("http://m4-datos-mercado:8084/api/v1/market/status?market=NYSE"),
                        eq(Map.class));
    }

    @Test
    void esMercadoAbierto_retornaFalseCuandoEstadoCerrado() {
        Map<String, Object> response = Map.of("estado", "CERRADO");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        boolean result = client.esMercadoAbierto("NYSE");

        assertFalse(result);
    }

    @Test
    void esMercadoAbierto_rechazaConsultaCuandoExcepcion() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("Timeout"));
        assertThrows(
                DatosMercadoNoDisponiblesException.class, () -> client.esMercadoAbierto("NYSE"));
    }

    @Test
    void esMercadoAbierto_rechazaRespuestaNula() {
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(null);
        assertThrows(
                DatosMercadoNoDisponiblesException.class, () -> client.esMercadoAbierto("NYSE"));
    }

    @Test
    void esMercadoAbierto_rechazaFaltaCampoEstado() {
        Map<String, Object> response = Map.of("otro", "valor");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        assertThrows(
                DatosMercadoNoDisponiblesException.class, () -> client.esMercadoAbierto("NYSE"));
    }

    @Test
    void esMercadoAbierto_caseInsensitive() {
        Map<String, Object> response = Map.of("estado", "abierto");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        boolean result = client.esMercadoAbierto("NYSE");

        assertTrue(result);
    }

    @Test
    void obtenerPrecioEstimado_retornaPrecioCuandoRespuestaExitosa() {
        Map<String, Object> response = Map.of("price", "250.75");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        BigDecimal result = client.obtenerPrecioEstimado("AAPL");

        assertEquals(new BigDecimal("250.75"), result);
        verify(restTemplate)
                .getForObject(eq("http://m4-datos-mercado:8084/api/v1/quotes/AAPL"), eq(Map.class));
    }

    @Test
    void obtenerPrecioEstimado_rechazaConsultaCuandoExcepcion() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("Timeout"));
        assertThrows(
                DatosMercadoNoDisponiblesException.class,
                () -> client.obtenerPrecioEstimado("AAPL"));
    }

    @Test
    void obtenerPrecioEstimado_rechazaRespuestaNula() {
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(null);
        assertThrows(
                DatosMercadoNoDisponiblesException.class,
                () -> client.obtenerPrecioEstimado("AAPL"));
    }

    @Test
    void obtenerPrecioEstimado_rechazaFaltaCampoPrice() {
        Map<String, Object> response = Map.of("symbol", "AAPL");
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        assertThrows(
                DatosMercadoNoDisponiblesException.class,
                () -> client.obtenerPrecioEstimado("AAPL"));
    }

    @Test
    void obtenerPrecioEstimado_conviertePriceNumero() {
        Map<String, Object> response = Map.of("price", 250.75);
        when(restTemplate.getForObject(anyString(), eq(Map.class))).thenReturn(response);

        BigDecimal result = client.obtenerPrecioEstimado("AAPL");

        assertEquals(new BigDecimal("250.75"), result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CERRADO", "PRE_MARKET", "AFTER_HOURS"})
    void sesionesFueraDeRuedaRegularSiguenCerradas(String estado) {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("estado", estado));
        assertFalse(client.esMercadoAbierto("NYSE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "NaN", "Infinity", "texto", ""})
    void preciosNoUtilizablesNoSeSustituyen(String value) {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", value));
        assertThrows(
                DatosMercadoNoDisponiblesException.class,
                () -> client.obtenerPrecioEstimado("AAPL"));
    }

    @Test void sessionUsesAuthoritativeEarlyClose(){
        var at=java.time.Instant.parse("2026-11-27T17:00:00Z");var close=java.time.Instant.parse("2026-11-27T18:00:00Z");
        when(restTemplate.getForObject(anyString(),eq(Map.class))).thenReturn(Map.of("market","NYSE","openAt","2026-11-27T14:30:00Z","closeAt",close.toString()));
        assertEquals(close,client.cierreSesion("NYSE",at));
        verify(restTemplate).getForObject("http://m4-datos-mercado:8084/api/v1/market/session?market=NYSE&at="+at,Map.class);
    }
    @ParameterizedTest @ValueSource(strings={"2026-11-27T17:00:00Z","garbage"})
    void missingOrPastSessionIsUnavailable(String close){
        var at=java.time.Instant.parse("2026-11-27T17:00:00Z");
        when(restTemplate.getForObject(anyString(),eq(Map.class))).thenReturn(Map.of("market","NYSE","openAt","2026-11-27T14:30:00Z","closeAt",close));
        assertThrows(DatosMercadoNoDisponiblesException.class,()->client.cierreSesion("NYSE",at));
    }
}
