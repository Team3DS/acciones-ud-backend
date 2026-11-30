package co.edu.udistrital.acciones.m8notificaciones.application.service;

import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class PlantillaAutenticacion {
    private static final DateTimeFormatter VIGENCIA =
            DateTimeFormatter.ofPattern(
                            "d 'de' MMMM 'de' yyyy 'a las' h:mm a", Locale.forLanguageTag("es-CO"))
                    .withZone(ZoneId.of("America/Bogota"));

    private PlantillaAutenticacion() {}

    public static String crear(
            String title, String message, String code, Instant expiry, String link) {
        String verification =
                code == null
                        ? ""
                        : """
<p style="margin:28px 0 12px;font-size:13px;color:#5a5a5a">TU CÓDIGO DE VERIFICACIÓN</p>
<div style="padding:24px 12px;border:1px solid #ded7c5;border-radius:8px;background:#faf8f2;text-align:center;font-family:Consolas,monospace;font-size:36px;line-height:1.4;letter-spacing:8px;font-weight:700;color:#171717">%s</div>
<p style="margin:14px 0 0;font-size:13px;line-height:1.6;color:#595959">Válido hasta el %s (hora de Bogotá). No compartas este código con nadie.</p>
"""
                                .formatted(escape(code), escape(VIGENCIA.format(expiry)));
        String action =
                link == null
                        ? ""
                        : """
<p style="margin:28px 0"><a href="%s" style="display:inline-block;padding:14px 22px;border-radius:6px;background:#b28b29;color:#111111;font-size:15px;font-weight:700;text-decoration:none">Restablecer contraseña</a></p>
"""
                                .formatted(escape(link));
        String notice =
                code == null
                        ? "Este es un mensaje automático de tu cuenta de Acciones UD."
                        : "Si no solicitaste este código, puedes ignorar este correo. Tu cuenta"
                                + " seguirá protegida.";
        return contenido(title, message, verification + action, notice, "Seguridad de tu cuenta");
    }

    public static String aviso(String title, String message) {
        return contenido(
                title,
                message,
                "",
                "Consulta el detalle en tu cuenta de Acciones UD. Puedes administrar tus preferencias"
                        + " de notificación desde la plataforma.",
                "Actividad de tu cuenta");
    }

    private static String contenido(
            String title, String message, String detail, String notice, String context) {
        return """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>%s</title></head>
<body style="margin:0;padding:32px 16px;background:#f4f4f3;font-family:Arial,Helvetica,sans-serif;color:#202020">
                <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="width:100%%;table-layout:fixed"><tr><td align="center">
                <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="width:100%%;max-width:560px;table-layout:fixed;background:#ffffff;border:1px solid #e3e3df;border-radius:12px;overflow:hidden">
<tr><td style="padding:28px 32px;background:#171717;border-top:4px solid #b28b29;font-size:22px;font-weight:700;letter-spacing:1px;color:#ffffff">Acciones<span style="color:#d7b96d">UD</span></td></tr>
<tr><td style="padding:32px"><h1 style="margin:0 0 18px;font-size:25px;line-height:1.3;letter-spacing:-0.5px;color:#171717">%s</h1>
<p style="margin:0;font-size:16px;line-height:1.7;overflow-wrap:anywhere;color:#444444">%s</p>%s
<p style="margin:28px 0 0;padding-top:22px;border-top:1px solid #e8e8e5;font-size:13px;line-height:1.7;color:#666666">%s</p>
</td></tr></table>
<p style="max-width:560px;margin:20px 0 0;font-size:12px;line-height:1.6;color:#6a6a6a">Acciones UD · %s</p>
</td></tr></table></body></html>
"""
                .formatted(
                        escape(title),
                        escape(title),
                        escape(message),
                        detail,
                        escape(notice),
                        escape(context));
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value);
    }
}
