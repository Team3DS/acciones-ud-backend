package co.edu.udistrital.acciones.m1identidad.application.dto;

import co.edu.udistrital.acciones.m1identidad.application.service.PasswordPolicy;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;

public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {
    @AssertTrue(message = "La contraseña debe tener al menos 10 caracteres, letras y números, y como máximo 72 bytes UTF-8")
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isPasswordValid() { return PasswordPolicy.isValidNewPassword(newPassword); }
    @Override
    public String toString() { return "ChangePasswordRequest[redacted]"; }
}
