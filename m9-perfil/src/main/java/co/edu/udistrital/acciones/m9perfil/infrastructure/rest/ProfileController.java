package co.edu.udistrital.acciones.m9perfil.infrastructure.rest;

import co.edu.udistrital.acciones.m9perfil.application.ProfileService;
import co.edu.udistrital.acciones.m9perfil.domain.*;
import co.edu.udistrital.acciones.m9perfil.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m9perfil.infrastructure.security.Caller;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class ProfileController {
    private final ProfileService profiles;
    private final RemoteClient remote;
    private final String identity;

    public ProfileController(ProfileService profiles, RemoteClient remote, @Value("${app.m1-base-url}") String identity) {
        this.profiles = profiles; this.remote = remote; this.identity = identity;
    }

    @GetMapping("/api/v1/profile")
    public ProfileResponse profile(@AuthenticationPrincipal Caller caller) {
        caller.requireUser();
        JsonNode user = remote.get(identity, "/api/v1/users/me", caller.token(), Map.of());
        return new ProfileResponse(user, profiles.get(caller.userId()));
    }

    @PutMapping("/api/v1/profile")
    public JsonNode identity(@Valid @RequestBody IdentityUpdate update, @AuthenticationPrincipal Caller caller) {
        caller.requireUser();
        return remote.request(HttpMethod.PUT, identity, "/api/v1/users/me", caller.token(), Map.of(), update, null);
    }

    @GetMapping("/api/v1/profile/preferences")
    public ProfilePreferences get(@AuthenticationPrincipal Caller caller) { caller.requireUser(); return profiles.get(caller.userId()); }

    @PutMapping("/api/v1/profile/preferences")
    public ProfilePreferences save(@Valid @RequestBody PreferenceUpdate update, @AuthenticationPrincipal Caller caller) {
        caller.requireUser(); return profiles.save(caller.userId(), update, caller.token());
    }

    @GetMapping("/internal/profile/{userId}/preferences")
    public ProfilePreferences internal(@PathVariable long userId, @AuthenticationPrincipal Caller caller) {
        if (caller.userId() == 900000005L) caller.requireService("m5-ordenes-ejecucion", 900000005L);
        else if (caller.userId() == 900000008L) caller.requireService("m8-notificaciones", 900000008L);
        else if (caller.userId() == 900000011L) caller.requireService("m11-reportes", 900000011L);
        else caller.requireService("m1-identidad", 900000001L);
        if (userId < 1) throw new IllegalArgumentException("Usuario inválido.");
        return profiles.get(userId);
    }

    @PostMapping("/internal/profile/{userId}/seed")
    public ProfilePreferences seed(@PathVariable long userId, @Valid @RequestBody SeedRequest seed, @AuthenticationPrincipal Caller caller) {
        caller.requireService("m1-identidad", 900000001L);
        return profiles.seed(userId, seed.markets(), seed.sectors(), caller.token());
    }

    public record ProfileResponse(JsonNode identity, ProfilePreferences preferences) {}
    public record IdentityUpdate(@Size(min = 1, max = 100) String nombres, @Size(min = 1, max = 100) String apellidos,
            @Size(max = 30) String celular, @Pattern(regexp = "PRINCIPIANTE|EXPERIMENTADO") String nivelInversionista,
            Boolean solicitaReporteMensual) {}
    public record SeedRequest(@NotNull @Size(max = 30) List<@Pattern(regexp = "[A-Z0-9_]{1,30}") String> markets,
            @NotNull @Size(max = 50) List<@Pattern(regexp = "[A-Z0-9_]{1,30}") String> sectors) {}
}
