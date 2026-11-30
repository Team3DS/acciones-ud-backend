package co.edu.udistrital.acciones.m1identidad.application.service;

import co.edu.udistrital.acciones.m1identidad.application.dto.LoginRequest;
import co.edu.udistrital.acciones.m1identidad.application.dto.RegisterUserRequest;
import co.edu.udistrital.acciones.m1identidad.application.port.out.MfaNotificationPort;
import co.edu.udistrital.acciones.m1identidad.application.port.out.UserRepositoryPort;
import co.edu.udistrital.acciones.m1identidad.application.usecase.RegisterUserUseCase;
import co.edu.udistrital.acciones.m1identidad.domain.User;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.CifradoService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.MfaService;
import co.edu.udistrital.acciones.m1identidad.infrastructure.service.RefreshTokenService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out.RegistrationProfileOutbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class UserApplicationService {
    private final UserRepositoryPort userRepository;
    private final RegisterUserUseCase registerUserUseCase;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final MfaService mfaService;
    private final CifradoService cifradoService;
    private final MfaNotificationPort mfaNotification;
    private final RegistrationProfileOutbox registrationProfiles;

    public UserApplicationService(UserRepositoryPort userRepository,
                                  RegisterUserUseCase registerUserUseCase,
                                  PasswordEncoder passwordEncoder,
                                  JwtService jwtService,
                                  RefreshTokenService refreshTokenService,
                                  MfaService mfaService,
                                  CifradoService cifradoService,
                                  MfaNotificationPort mfaNotification) {
        this(userRepository, registerUserUseCase, passwordEncoder, jwtService, refreshTokenService,
                mfaService, cifradoService, mfaNotification, null);
    }

    @Autowired
    public UserApplicationService(UserRepositoryPort userRepository, RegisterUserUseCase registerUserUseCase,
            PasswordEncoder passwordEncoder, JwtService jwtService, RefreshTokenService refreshTokenService,
            MfaService mfaService, CifradoService cifradoService, MfaNotificationPort mfaNotification,
            RegistrationProfileOutbox registrationProfiles) {
        this.userRepository = userRepository;
        this.registerUserUseCase = registerUserUseCase;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.mfaService = mfaService;
        this.cifradoService = cifradoService;
        this.mfaNotification = mfaNotification;
        this.registrationProfiles = registrationProfiles;
    }

    public User register(RegisterUserRequest req) {
        if (!PasswordPolicy.isValidNewPassword(req.password())) {
            throw new IllegalArgumentException("La contraseña debe tener al menos 10 caracteres, letras y números, y como máximo 72 bytes UTF-8");
        }
        if (!Boolean.TRUE.equals(req.aceptoPoliticaDatos())) {
            throw new IllegalArgumentException("Debes aceptar la política de tratamiento de datos");
        }
        if (registrationProfiles != null) registrationProfiles.validateInterests(req.sectoresInteres());
        User user = new User();
        user.setNombres(req.nombres());
        user.setApellidos(req.apellidos());
        user.setCorreo(req.correo());
        user.setNivelInversionista(req.nivelInversionista());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setTipoDocumento(req.tipoDocumento());
        String documento = req.numeroDocumento().trim();
        user.setNumeroDocumentoCifrado(cifradoService.encrypt(documento));
        user.setNumeroDocumentoHash(cifradoService.hmacSha256(documento).getBytes(StandardCharsets.UTF_8));
        user.setCelularCifrado(cifradoService.encrypt(req.celular()));
        user.setAceptoPoliticaDatos(true);
        User saved = registerUserUseCase.execute(user);
        if (registrationProfiles != null) {
            registrationProfiles.enqueue(saved.getId(), req.mercadosInteres(), req.sectoresInteres());
        }
        return saved;
    }

    public Map<String, Object> registerAndRequestVerification(RegisterUserRequest request) {
        User user = register(request);
        String code = mfaService.generateAndStore(user.getId());
        Instant expiresAt = Instant.now().plus(MfaService.TTL);
        mfaNotification.registroSolicitado(user.getId(), user.getCorreo(), code, expiresAt);
        return Map.of("id", user.getId(), "userId", user.getId(), "correo", user.getCorreo(),
                "requiresMfa", true, "expiresAt", expiresAt.toString());
    }

    /**
     * Primer paso del inicio de sesión: valida las credenciales, genera el código MFA y lo envía al correo
     * del usuario a través de M8. Los tokens se entregan solo después de verificar el código (RNF de MFA).
     */
    public Map<String, Object> login(LoginRequest req) {
        User user = userRepository.findByCorreoForUpdate(req.correo())
                .orElseThrow(() -> new IllegalArgumentException("Credenciales inválidas"));
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw new IllegalArgumentException("Credenciales inválidas");
        }
        if ("BLOQUEADO".equals(user.getEstadoUsuario())) {
            throw new IllegalArgumentException("El usuario está bloqueado. Contacta al administrador.");
        }
        String code = mfaService.generateAndStore(user.getId());
        Instant expiresAt = Instant.now().plus(MfaService.TTL);
        mfaNotification.codigoSolicitado(user.getId(), user.getCorreo(), code, expiresAt);

        Map<String, Object> challenge = new LinkedHashMap<>();
        challenge.put("userId", user.getId());
        challenge.put("requiresMfa", true);
        challenge.put("expiresAt", expiresAt.toString());
        return challenge;
    }

    /**
     * Segundo paso: si el código es correcto emite el access token y el refresh token.
     * Si no, responde {@code verified=false} sin tokens.
     */
    public Map<String, Object> verifyMfa(Long userId, String code) {
        Map<String, Object> result = new LinkedHashMap<>();
        Optional<User> user = userId == null ? Optional.empty() : userRepository.findByIdForUpdate(userId);
        if (user.isEmpty() || code == null || "BLOQUEADO".equals(user.get().getEstadoUsuario())
                || !mfaService.verify(userId, code)) {
            result.put("verified", false);
            return result;
        }
        if ("PENDIENTE_VERIFICACION".equals(user.get().getEstadoUsuario())) {
            user.get().setCorreoVerificadoEn(OffsetDateTime.now());
            user.get().setEstadoUsuario("ACTIVO");
            userRepository.save(user.get());
        }
        String refreshToken = UUID.randomUUID().toString();
        refreshTokenService.store(userId, refreshToken);
        String accessToken = jwtService.generateAccessToken(userId);
        result.put("verified", true);
        result.put("userId", userId);
        result.put("accessToken", accessToken);
        result.put("refreshToken", refreshToken);
        result.put("tokenType", "Bearer");
        return result;
    }

    public void logout(Long userId) {
        refreshTokenService.revoke(userId);
    }

    public Optional<String> refresh(Long userId, String refreshToken) {
        if (userId == null || userId <= 0 || refreshToken == null || refreshToken.isBlank()) return Optional.empty();
        Optional<User> user = userRepository.findByIdForUpdate(userId);
        if (user.isEmpty() || "BLOQUEADO".equals(user.get().getEstadoUsuario())) return Optional.empty();
        String stored = refreshTokenService.get(userId);
        if (stored == null || !stored.equals(refreshToken)) return Optional.empty();
        return Optional.of(jwtService.generateAccessToken(userId));
    }

    public co.edu.udistrital.acciones.m1identidad.application.dto.UserInfoResponse getUserProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado con id: " + userId));
        return new co.edu.udistrital.acciones.m1identidad.application.dto.UserInfoResponse(
                user.getId(),
                user.getCorreo(),
                user.getNombres(),
                user.getApellidos(),
                user.getNivelInversionista(),
                Set.copyOf(jwtService.rolesDe(userId)),
                user.getEstadoUsuario(),
                Boolean.TRUE.equals(user.getSolicitaReporteMensual())
        );
    }

    @Transactional(readOnly = true)
    public Optional<String> notificationEmail(Long userId) {
        return userRepository.findById(userId).map(User::getCorreo);
    }
}
