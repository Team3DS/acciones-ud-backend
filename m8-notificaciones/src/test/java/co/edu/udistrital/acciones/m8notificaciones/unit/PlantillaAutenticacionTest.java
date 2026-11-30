package co.edu.udistrital.acciones.m8notificaciones.unit;

import static org.assertj.core.api.Assertions.assertThat;

import co.edu.udistrital.acciones.m8notificaciones.application.service.PlantillaAutenticacion;
import co.edu.udistrital.acciones.m8notificaciones.domain.Correo;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

class PlantillaAutenticacionTest {
    @Test
    void muestraCodigoVigenciaDeBogotaYEnlaceConDatosEscapados() throws Exception {
        String html =
                PlantillaAutenticacion.crear(
                        "Verifica tu correo en Acciones UD",
                        "Ingresa este código para continuar.",
                        "483921",
                        Instant.parse("2026-11-27T18:35:00Z"),
                        "https://accionesud.site/#password-reset?email=a%40example.test&code=483921");
        assertThat(html)
                .contains(
                        "483921",
                        "27 de noviembre de 2026",
                        "1:35",
                        "hora de Bogotá",
                        "No compartas este código",
                        "Si no solicitaste",
                        "&amp;code=483921",
                        "lang=\"es\"");
        assertThat(html).doesNotContain("<script", "<img", "18:35:00Z");
        Files.writeString(Path.of("target/mail-preview.html"), html);
    }

    @Test
    void escapaContenidoYNoInventaCodigoParaMensajesSinOtp() {
        String html =
                PlantillaAutenticacion.crear(
                        "<script>title</script>",
                        "<b>texto</b>",
                        null,
                        Instant.parse("2026-11-27T18:35:00Z"),
                        null);
        assertThat(html).contains("&lt;script&gt;title&lt;/script&gt;", "&lt;b&gt;texto&lt;/b&gt;");
        assertThat(html)
                .doesNotContain("<script>", "CÓDIGO DE VERIFICACIÓN", "Restablecer contraseña");
    }

    @Test
    void avisosCompartenMarcaYEscapanContenidoSinMostrarBloqueOtp() {
        String html = PlantillaAutenticacion.aviso("Orden <42>", "Precio < USD 200 & saldo");
        assertThat(html)
                .contains(
                        "<!doctype html>",
                        "background:#171717",
                        "border-top:4px solid #b28b29",
                        "Orden &lt;42&gt;",
                        "Precio &lt; USD 200 &amp; saldo",
                        "Actividad de tu cuenta",
                        "preferencias de notificaci&oacute;n");
        assertThat(html).doesNotContain("CÓDIGO DE VERIFICACIÓN", "Seguridad de tu cuenta");
    }

    @Test
    void sigueLeyendoCorreosCifradosPendientesConFormatoAnterior() throws Exception {
        Correo legacy =
                new ObjectMapper()
                        .readValue(
                                "{\"userId\":1,\"to\":\"fixture@example.test\",\"subject\":\"Aviso\",\"html\":\"Contenido\"}",
                                Correo.class);
        assertThat(legacy.prepared()).isFalse();
        assertThat(legacy.inReplyTo()).isNull();
        assertThat(legacy.subject()).isEqualTo("Aviso");
        String serialized =
                new ObjectMapper()
                        .writeValueAsString(
                                new Correo(
                                        1,
                                        "fixture@example.test",
                                        "Aviso",
                                        "Contenido",
                                        "<root@example.test>",
                                        true));
        assertThat(serialized).doesNotContain("inReplyTo", "prepared", "root@example.test");
        var rollback = new ObjectMapper().readValue(serialized, CorreoAnterior.class);
        assertThat(rollback.subject()).isEqualTo("Aviso");
    }

    record CorreoAnterior(long userId, String to, String subject, String html) {}
}
