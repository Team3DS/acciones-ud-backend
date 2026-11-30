package co.edu.udistrital.acciones.m8notificaciones.domain;

public record Correo(
        long userId,
        String to,
        String subject,
        String html,
        @com.fasterxml.jackson.annotation.JsonIgnore String inReplyTo,
        @com.fasterxml.jackson.annotation.JsonIgnore boolean prepared) {
    public Correo(long userId, String to, String subject, String html) {
        this(userId, to, subject, html, null, false);
    }

    @Override
    public String toString() {
        return "Correo[contenido protegido]";
    }
}
