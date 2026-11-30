package co.edu.udistrital.acciones.m1identidad.application.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import co.edu.udistrital.acciones.m1identidad.application.service.PasswordPolicy;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import java.util.Set;

public record RegisterUserRequest(
    @NotBlank String nombres,
    @NotBlank String apellidos,
    @NotBlank String tipoDocumento,
    @NotBlank String numeroDocumento,
    @Email @NotBlank String correo,
    @NotBlank String password,
    @NotBlank String nivelInversionista,
    @JsonAlias("telefono") @NotBlank String celular,
    @NotNull @AssertTrue Boolean aceptoPoliticaDatos,
    @Size(max = 2) Set<@Pattern(regexp = "NYSE|NASDAQ") String> mercadosInteres,
    @Size(max = 20) Set<@Pattern(regexp = "[A-Z0-9_]{1,30}") String> sectoresInteres
) {
    public RegisterUserRequest(String nombres, String apellidos, String tipoDocumento,
            String numeroDocumento, String correo, String password, String nivelInversionista,
            String celular) {
        this(nombres, apellidos, tipoDocumento, numeroDocumento, correo, password,
                nivelInversionista, celular, true, Set.of(), Set.of());
    }

    @AssertTrue(message = "La contraseña debe tener al menos 10 caracteres, letras y números, y como máximo 72 bytes UTF-8")
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isPasswordValid() {
        return PasswordPolicy.isValidNewPassword(password);
    }

    @Override
    public String toString() { return "RegisterUserRequest[redacted]"; }
}
