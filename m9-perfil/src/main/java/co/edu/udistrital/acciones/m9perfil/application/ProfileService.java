package co.edu.udistrital.acciones.m9perfil.application;

import co.edu.udistrital.acciones.m9perfil.domain.*;
import co.edu.udistrital.acciones.m9perfil.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m9perfil.infrastructure.persistence.ProfileStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ProfileService {
    private final ProfileStore store;
    private final RemoteClient remote;
    private final String catalog;

    public ProfileService(ProfileStore store, RemoteClient remote, @Value("${app.m3-base-url}") String catalog) {
        this.store = store; this.remote = remote; this.catalog = catalog;
    }

    public ProfilePreferences get(long userId) { return store.get(userId); }

    public ProfilePreferences save(long userId, PreferenceUpdate update, String token) {
        validateInterests(update.markets(), update.sectors(), token);
        return store.save(userId, update);
    }

    public ProfilePreferences seed(long userId, List<String> markets, List<String> sectors, String token) {
        if (userId < 1) throw new IllegalArgumentException("Usuario inválido.");
        validateInterests(markets, sectors, token);
        return store.seed(userId, markets.stream().distinct().sorted().toList(), sectors.stream().distinct().sorted().toList());
    }

    private void validateInterests(List<String> markets, List<String> sectors, String token) {
        if (!markets.isEmpty()) {
            Set<String> codes = new HashSet<>();
            for (boolean enabled : List.of(true, false)) {
                JsonNode rows = remote.get(catalog, "/api/v1/markets", token, Map.of("enabled", enabled));
                rows.forEach(row -> codes.add(row.path("code").asText()));
            }
            if (!codes.containsAll(markets)) throw new IllegalArgumentException("Hay mercados que no existen en el catálogo.");
        }
        if (!sectors.isEmpty()) {
            Set<String> codes = new HashSet<>();
            remote.get(catalog, "/api/v1/instruments/sectors", token, Map.of()).forEach(row -> codes.add(row.path("code").asText()));
            if (!codes.containsAll(sectors)) throw new IllegalArgumentException("Hay sectores que no existen en el catálogo.");
        }
    }
}
