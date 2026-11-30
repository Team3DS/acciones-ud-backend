package co.edu.udistrital.acciones.m1identidad.unit;

import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.UsuarioRolJpaRepository;
import co.edu.udistrital.acciones.m1identidad.infrastructure.config.JwtProperties;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtServiceRolesTest {

    private static final String SECRETO = "test-secret-key-for-testing-purposes-only-32-chars-minimum";

    private static JwtProperties propiedades() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRETO);
        props.setAccessTtlSeconds(900);
        return props;
    }

    private static Object rolesDelToken(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8)))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .get("roles");
    }

    @Test
    void usuarioSinAsignacionesEsInversionista() {
        UsuarioRolJpaRepository roles = mock(UsuarioRolJpaRepository.class);
        when(roles.findRolesByUsuarioId(7L)).thenReturn(List.of());

        String token = new JwtService(propiedades(), roles).generateAccessToken(7L);

        assertEquals(List.of("INVERSIONISTA"), rolesDelToken(token));
    }

    @Test
    void administradorNoRecibeRolDeInversionista() {
        UsuarioRolJpaRepository roles = mock(UsuarioRolJpaRepository.class);
        when(roles.findRolesByUsuarioId(1L)).thenReturn(List.of("ADMINISTRADOR"));

        String token = new JwtService(propiedades(), roles).generateAccessToken(1L);

        assertEquals(List.of("ADMINISTRADOR"), rolesDelToken(token));
    }

    @Test
    void directivoNoRecibeRolDeInversionista() {
        UsuarioRolJpaRepository roles = mock(UsuarioRolJpaRepository.class);
        when(roles.findRolesByUsuarioId(7L)).thenReturn(List.of("DIRECTIVO"));
        JwtService service = new JwtService(propiedades(), roles);

        assertEquals(List.of("DIRECTIVO"), service.rolesDe(7L));
        assertEquals(service.rolesDe(7L), rolesDelToken(service.generateAccessToken(7L)));
    }

    @Test
    void inversionistaExplicitoConservaSuRol() {
        UsuarioRolJpaRepository roles = mock(UsuarioRolJpaRepository.class);
        when(roles.findRolesByUsuarioId(3L)).thenReturn(List.of("INVERSIONISTA"));

        assertEquals(List.of("INVERSIONISTA"), rolesDelToken(new JwtService(propiedades(), roles).generateAccessToken(3L)));
    }

    @Test
    void gestoresTienenPrecedenciaSobreAsignacionesMixtasAntiguas() {
        UsuarioRolJpaRepository roles = mock(UsuarioRolJpaRepository.class);
        when(roles.findRolesByUsuarioId(8L)).thenReturn(List.of("INVERSIONISTA", "ADMINISTRADOR"));
        when(roles.findRolesByUsuarioId(7L)).thenReturn(List.of("INVERSIONISTA", "DIRECTIVO"));
        when(roles.findRolesByUsuarioId(10L)).thenReturn(List.of("INVERSIONISTA", "DIRECTIVO", "ADMINISTRADOR"));
        when(roles.findRolesByUsuarioId(11L)).thenReturn(List.of("INVERSIONISTA", "ADMIN"));
        JwtService service = new JwtService(propiedades(), roles);

        assertEquals(List.of("ADMINISTRADOR"), rolesDelToken(service.generateAccessToken(8L)));
        assertEquals(List.of("DIRECTIVO"), rolesDelToken(service.generateAccessToken(7L)));
        assertEquals(List.of("ADMINISTRADOR", "DIRECTIVO"), rolesDelToken(service.generateAccessToken(10L)));
        assertEquals(List.of("ADMIN"), rolesDelToken(service.generateAccessToken(11L)));
    }

    @Test
    void identidadInternaDePerfilConservaSoloSistemaYSuIssuer() {
        JwtService service = new JwtService(propiedades());
        var claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8)))
                .build().parseSignedClaims(service.profileServiceToken()).getPayload();

        assertEquals(List.of("SISTEMA"), claims.get("roles"));
        assertEquals("900000001", claims.getSubject());
        assertEquals("m1-identidad", claims.getIssuer());
    }

    @Test
    void sinRepositorioSoloQuedaInversionista() {
        String token = new JwtService(propiedades()).generateAccessToken(3L);

        assertEquals(List.of("INVERSIONISTA"), rolesDelToken(token));
    }
}
