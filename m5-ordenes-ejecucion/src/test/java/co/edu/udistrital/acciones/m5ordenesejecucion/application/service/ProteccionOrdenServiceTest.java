package co.edu.udistrital.acciones.m5ordenesejecucion.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.in.CrearOrdenUseCase.CrearOrdenCommand;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out.*;
import co.edu.udistrital.acciones.m5ordenesejecucion.domain.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

class ProteccionOrdenServiceTest {
    PoliticaOrdenPort policy;
    LimiteOrdenRepositoryPort repository;
    DatosMercadoClientPort quotes;
    ProteccionOrdenService service;
    UUID clientId = UUID.randomUUID();

    @BeforeEach
    void setup() {
        policy = mock(PoliticaOrdenPort.class);
        repository = mock(LimiteOrdenRepositoryPort.class);
        quotes = mock(DatosMercadoClientPort.class);
        service = new ProteccionOrdenService(policy, repository, quotes);
    }

    @Test
    void precioClienteNoPuedeEvitarElSegundoOtp() {
        when(policy.preferencias(7))
                .thenReturn(new PoliticaOrdenPort.Preferencias(null, new BigDecimal("500")));
        when(quotes.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("100"));
        UUID id = UUID.randomUUID();
        when(policy.challenge(eq(7L), anyString()))
                .thenReturn(new PoliticaOrdenPort.Challenge(id, Instant.now().plusSeconds(300)));
        assertThatThrownBy(
                        () ->
                                service.validar(
                                        command(10, new BigDecimal("0.01"), null, null), clientId))
                .isInstanceOf(ProteccionOrdenException.class)
                .satisfies(
                        error -> {
                            var protection = (ProteccionOrdenException) error;
                            assertThat(protection.status()).isEqualTo(428);
                            assertThat(protection.challengeId()).isEqualTo(id);
                            assertThat(protection.clientOrderId()).isEqualTo(clientId);
                        });
        verify(policy, never()).consume(anyLong(), any(), anyString(), anyString());
    }

    @Test
    void limiteDiarioSeEvaluaAntesDeEnviarOtroCodigo() {
        when(policy.preferencias(7))
                .thenReturn(new PoliticaOrdenPort.Preferencias(2, new BigDecimal("500")));
        when(repository.contar(eq(7L), any(), any())).thenReturn(2L);
        assertThatThrownBy(() -> service.validar(command(10, BigDecimal.ONE, null, null), clientId))
                .isInstanceOf(ProteccionOrdenException.class)
                .satisfies(
                        error ->
                                assertThat(((ProteccionOrdenException) error).code())
                                        .isEqualTo("DAILY_ORDER_LIMIT"));
        verify(policy, never()).challenge(anyLong(), anyString());
        verifyNoInteractions(quotes);
    }

    @Test
    void huellaVinculaUsuarioOrdenCantidadYPreciosPeroNoEstimacionCliente() {
        String digest =
                ProteccionOrdenService.digest(command(10, BigDecimal.ONE, null, null), clientId);
        assertThat(
                        ProteccionOrdenService.digest(
                                command(10, new BigDecimal("100"), null, null), clientId))
                .isEqualTo(digest);
        assertThat(ProteccionOrdenService.digest(command(11, BigDecimal.ONE, null, null), clientId))
                .isNotEqualTo(digest);
        assertThat(
                        ProteccionOrdenService.digest(
                                command(10, BigDecimal.ONE, null, null), UUID.randomUUID()))
                .isNotEqualTo(digest);
    }

    @Test
    void confirmaConLaMismaHuellaAunqueCambieLaCotizacionYNoPideOtroCodigo() {
        when(policy.preferencias(7))
                .thenReturn(new PoliticaOrdenPort.Preferencias(null, new BigDecimal("500")));
        when(quotes.obtenerPrecioEstimado("AAPL")).thenReturn(new BigDecimal("40"));
        UUID challenge = UUID.randomUUID();
        var command = command(10, BigDecimal.ONE, challenge, "123456");
        service.validar(command, clientId);
        verify(policy)
                .consume(7, challenge, ProteccionOrdenService.digest(command, clientId), "123456");
        verify(policy, never()).challenge(anyLong(), anyString());
    }

    @Test
    void fuenteNoDisponibleNoPromuevePrecioInventadoNiAutoriza() {
        when(policy.preferencias(7))
                .thenReturn(new PoliticaOrdenPort.Preferencias(null, new BigDecimal("500")));
        when(quotes.obtenerPrecioEstimado("AAPL")).thenReturn(null);
        assertThatThrownBy(() -> service.validar(command(10, BigDecimal.ONE, null, null), clientId))
                .isInstanceOf(ProteccionOrdenException.class);
        verify(policy, never()).challenge(anyLong(), anyString());
        verify(policy, never()).consume(anyLong(), any(), anyString(), anyString());
    }

    private CrearOrdenCommand command(
            int quantity, BigDecimal estimate, UUID challenge, String code) {
        return new CrearOrdenCommand(
                7L,
                1L,
                "AAPL",
                TipoOrden.MARKET,
                LadoOrden.COMPRA,
                VigenciaOrden.DIA,
                quantity,
                null,
                null,
                estimate,
                clientId,
                challenge,
                code);
    }
}
