package co.edu.udistrital.acciones.m1identidad.application.service;

import co.edu.udistrital.acciones.m1identidad.application.dto.ChangePasswordRequest;
import co.edu.udistrital.acciones.m1identidad.application.dto.UpdateUserRequest;
import co.edu.udistrital.acciones.m1identidad.application.port.out.PasswordResetCompletionPort;
import co.edu.udistrital.acciones.m1identidad.application.port.out.UserRepositoryPort;
import co.edu.udistrital.acciones.m1identidad.domain.User;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.CifradoService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.MfaService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.RefreshTokenService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Service
@Transactional
public class UserManagementService {
    private final UserRepositoryPort users;
    private final JdbcTemplate sql;
    private final CifradoService encryption;
    private final PasswordEncoder passwords;
    private final RefreshTokenService refresh;
    private final MfaService mfa;
    private final PasswordResetCompletionPort notifications;

    public UserManagementService(UserRepositoryPort users, JdbcTemplate sql, CifradoService encryption,
            PasswordEncoder passwords, RefreshTokenService refresh, MfaService mfa,
            PasswordResetCompletionPort notifications) {
        this.users = users;
        this.sql = sql;
        this.encryption = encryption;
        this.passwords = passwords;
        this.refresh = refresh;
        this.mfa = mfa;
        this.notifications = notifications;
    }

    public void update(Long id, UpdateUserRequest request) {
        User user = editable(id);
        if (request.nombres() != null) user.setNombres(nonBlank(request.nombres()));
        if (request.apellidos() != null) user.setApellidos(nonBlank(request.apellidos()));
        if (request.celular() != null) user.setCelularCifrado(encryption.encrypt(nonBlank(request.celular())));
        if (request.nivelInversionista() != null) user.setNivelInversionista(request.nivelInversionista());
        if (request.solicitaReporteMensual() != null) user.setSolicitaReporteMensual(request.solicitaReporteMensual());
        user.setActualizadoEn(OffsetDateTime.now());
        users.save(user);
    }

    public void password(Long id, ChangePasswordRequest request) {
        User user = editable(id);
        if (!PasswordPolicy.isValidNewPassword(request.newPassword())) throw new IllegalArgumentException("Contraseña nueva inválida");
        if (!passwords.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La contraseña actual es incorrecta");
        }
        user.setPasswordHash(passwords.encode(request.newPassword()));
        user.setActualizadoEn(OffsetDateTime.now());
        users.save(user);
        notifications.register(id, user.getCorreo());
        refresh.revoke(id);
        mfa.revoke(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(int page, int size, String query) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, 100);
        if (safePage > 100000) throw new IllegalArgumentException("Página inválida");
        String pattern = "%" + (query == null ? "" : query.strip()) + "%";
        var content = sql.queryForList("""
                select id,correo,nombres,apellidos,nivel_inversionista as "nivelInversionista",
                    estado_usuario as "estadoUsuario",creado_en as "creadoEn" from usuario
                where correo ilike ? or nombres ilike ? or apellidos ilike ?
                order by id limit ? offset ?
                """, pattern, pattern, pattern, safeSize, safePage * safeSize);
        Long total = sql.queryForObject("""
                select count(*) from usuario
                where correo ilike ? or nombres ilike ? or apellidos ilike ?
                """, Long.class, pattern, pattern, pattern);
        return Map.of("content", content, "page", safePage, "size", safeSize,
                "totalElements", total == null ? 0 : total, "totalPages", total == null ? 0 : (total + safeSize - 1) / safeSize);
    }

    public void status(Long id, Long actor, String state, String reason) {
        if (!Set.of("ACTIVO", "OPERACIONES_RESTRINGIDAS", "BLOQUEADO").contains(state)) throw new IllegalArgumentException("Estado inválido");
        if (reason == null || reason.isBlank() || reason.length() > 500) throw new IllegalArgumentException("Indica un motivo de hasta 500 caracteres");
        User administrator = editable(actor);
        if (id.equals(actor) && !"ACTIVO".equals(state)) throw new IllegalArgumentException("No puedes bloquear tu propia cuenta");
        User user = users.findByIdForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (state.equals(user.getEstadoUsuario())) return;
        user.setEstadoUsuario(state);
        user.setActualizadoEn(OffsetDateTime.now());
        users.save(user);
        sql.update("""
                insert into historial_estado_usuario(usuario_id,estado_usuario,cambiado_por_usuario_id,motivo,cambiado_en)
                values (?,?,?,?,now())
                """, id, state, administrator.getId(), reason.strip());
        if ("BLOQUEADO".equals(state)) { refresh.revoke(id); mfa.revoke(id); }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> tradingStatus(Long id) {
        User user = users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return Map.of("userId", id, "estadoUsuario", user.getEstadoUsuario(),
                "tradingAllowed", "ACTIVO".equals(user.getEstadoUsuario()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> statistics(OffsetDateTime from, OffsetDateTime to) {
        if (from != null && to != null && !from.isBefore(to)) throw new IllegalArgumentException("Periodo inválido");
        var result = new LinkedHashMap<String, Object>();
        result.put("registeredUsers", sql.queryForObject("select count(*) from usuario", Long.class));
        result.put("registeredInPeriod", sql.queryForObject("""
                select count(*) from usuario
                where (?::timestamptz is null or creado_en>=?)
                    and (?::timestamptz is null or creado_en<?)
                """, Long.class, from, from, to, to));
        result.put("activeUsers", sql.queryForObject("select count(*) from usuario where estado_usuario='ACTIVO'", Long.class));
        result.put("byLevel", sql.queryForList("select nivel_inversionista as level,count(*) as count from usuario group by nivel_inversionista order by nivel_inversionista"));
        result.put("definition", "activeUsers counts ACTIVO account state");
        result.put("from", from);
        result.put("to", to);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> monthlySubscribers(int page, int size) {
        int safeSize = Math.clamp(size, 1, 100);
        if (page < 0 || page > 100000) throw new IllegalArgumentException("Página inválida");
        var content = sql.queryForList("""
                select u.id as "userId",u.correo as email from usuario u
                where u.solicita_reporte_mensual=true and u.estado_usuario='ACTIVO'
                and not exists (select 1 from usuario_rol r where r.usuario_id=u.id
                    and r.rol in ('ADMINISTRADOR','DIRECTIVO','ADMIN'))
                order by u.id limit ? offset ?
                """, safeSize + 1, page * safeSize);
        boolean last = content.size() <= safeSize;
        return Map.of("content", content.stream().limit(safeSize).toList(), "last", last, "page", page, "size", safeSize);
    }

    private User editable(Long id) {
        User user = users.findByIdForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if ("BLOQUEADO".equals(user.getEstadoUsuario())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Usuario bloqueado");
        return user;
    }

    private String nonBlank(String value) {
        if (value.isBlank()) throw new IllegalArgumentException("Los datos no pueden quedar vacíos");
        return value.strip();
    }
}
