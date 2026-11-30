package co.edu.udistrital.acciones.m6portafolio.infrastructure.security;

import java.util.Set;

public record AuthenticatedUser(Long userId, Set<String> roles, String issuer) {

    public static final String ROL_ADMINISTRADOR = "ADMINISTRADOR";
    public static final String ROL_SISTEMA = "SISTEMA";

    public AuthenticatedUser {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public AuthenticatedUser(Long userId, Set<String> roles) {
        this(userId, roles, null);
    }

    public boolean esAdministrador() {
        return roles.contains(ROL_ADMINISTRADOR);
    }

    public boolean esSistema() {
        return roles.contains(ROL_SISTEMA);
    }
}
