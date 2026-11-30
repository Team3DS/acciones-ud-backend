package co.edu.udistrital.acciones.m1identidad.application.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateUserRequest(
        @Size(min = 1, max = 100) String nombres,
        @Size(min = 1, max = 100) String apellidos,
        @Size(min = 7, max = 20) String celular,
        @Pattern(regexp = "PRINCIPIANTE|EXPERIMENTADO|AVANZADO") String nivelInversionista,
        Boolean solicitaReporteMensual) {
    @Override
    public String toString() { return "UpdateUserRequest[redacted]"; }
}
