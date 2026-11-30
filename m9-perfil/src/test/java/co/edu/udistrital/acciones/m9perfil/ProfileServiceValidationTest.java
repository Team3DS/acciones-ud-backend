package co.edu.udistrital.acciones.m9perfil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import co.edu.udistrital.acciones.m9perfil.application.ProfileService;
import co.edu.udistrital.acciones.m9perfil.domain.PreferenceUpdate;
import co.edu.udistrital.acciones.m9perfil.domain.ProfilePreferences;
import co.edu.udistrital.acciones.m9perfil.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m9perfil.infrastructure.persistence.ProfileStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ProfileServiceValidationTest {
    private static final String CATALOG = "http://catalog.fixture";
    private static final String TOKEN = "fixture-profile-session";
    private final ProfileStore store = mock(ProfileStore.class);
    private final RemoteClient remote = mock(RemoteClient.class);
    private final ProfileService service = new ProfileService(store, remote, CATALOG);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void emptyInterestsDoNotRequireCatalogAvailability() {
        var update = update(List.of(), List.of());
        var saved = ProfilePreferences.initial(17);
        when(store.save(17, update)).thenReturn(saved);

        assertThat(service.save(17, update, TOKEN)).isSameAs(saved);
        verify(store).save(17, update);
        verifyNoInteractions(remote);
    }

    @Test
    void existingDisabledMarketsRemainValidPreferencesAndUseTheOwnersToken() throws Exception {
        when(remote.get(CATALOG, "/api/v1/markets", TOKEN, Map.of("enabled", true)))
            .thenReturn(mapper.readTree("[{\"code\":\"NASDAQ\"}]"));
        when(remote.get(CATALOG, "/api/v1/markets", TOKEN, Map.of("enabled", false)))
            .thenReturn(mapper.readTree("[{\"code\":\"NYSE\"}]"));
        when(remote.get(CATALOG, "/api/v1/instruments/sectors", TOKEN, Map.of()))
            .thenReturn(mapper.readTree("[{\"code\":\"SALUD\"}]"));
        var update = update(List.of("NYSE"), List.of("SALUD"));
        when(store.save(17, update)).thenReturn(ProfilePreferences.initial(17));

        service.save(17, update, TOKEN);

        verify(remote).get(CATALOG, "/api/v1/markets", TOKEN, Map.of("enabled", true));
        verify(remote).get(CATALOG, "/api/v1/markets", TOKEN, Map.of("enabled", false));
        verify(remote).get(CATALOG, "/api/v1/instruments/sectors", TOKEN, Map.of());
        verify(store).save(17, update);
    }

    @Test
    void anUnknownMarketIsRejectedBeforeSavingOrConsultingSectors() throws Exception {
        when(remote.get(eq(CATALOG), eq("/api/v1/markets"), eq(TOKEN), anyMap()))
            .thenReturn(mapper.readTree("[{\"code\":\"NASDAQ\"}]"));

        assertThatThrownBy(() -> service.save(17, update(List.of("UNKNOWN"), List.of("SALUD")), TOKEN))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("mercados");

        verifyNoInteractions(store);
        verify(remote, never()).get(any(), eq("/api/v1/instruments/sectors"), any(), anyMap());
    }

    @Test
    void anUnknownSectorIsRejectedWithoutQueryingMarketsOrSaving() throws Exception {
        when(remote.get(CATALOG, "/api/v1/instruments/sectors", TOKEN, Map.of()))
            .thenReturn(mapper.readTree("[{\"code\":\"SALUD\"}]"));

        assertThatThrownBy(() -> service.save(17, update(List.of(), List.of("UNKNOWN")), TOKEN))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sectores");

        verify(remote, never()).get(any(), eq("/api/v1/markets"), any(), anyMap());
        verifyNoInteractions(store);
    }

    @Test
    void catalogFailureDoesNotReplaceAnExistingProfileWithDefaultValues() {
        var unavailable = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Fixture catalog unavailable");
        when(remote.get(eq(CATALOG), eq("/api/v1/markets"), eq(TOKEN), anyMap())).thenThrow(unavailable);

        assertThatThrownBy(() -> service.save(17, update(List.of("NYSE"), List.of()), TOKEN))
            .isSameAs(unavailable);

        verifyNoInteractions(store);
    }

    @Test
    void registrationSeedIsValidatedThenDeduplicatedAndSorted() throws Exception {
        when(remote.get(eq(CATALOG), eq("/api/v1/markets"), eq(TOKEN), anyMap()))
            .thenReturn(mapper.readTree("[{\"code\":\"NYSE\"},{\"code\":\"NASDAQ\"}]"));
        when(remote.get(CATALOG, "/api/v1/instruments/sectors", TOKEN, Map.of()))
            .thenReturn(mapper.readTree("[{\"code\":\"SALUD\"},{\"code\":\"ENERGIA\"}]"));
        var saved = ProfilePreferences.initial(17);
        when(store.seed(17, List.of("NASDAQ", "NYSE"), List.of("ENERGIA", "SALUD"))).thenReturn(saved);

        assertThat(service.seed(17, List.of("NYSE", "NASDAQ", "NYSE"), List.of("SALUD", "ENERGIA", "SALUD"), TOKEN))
            .isSameAs(saved);
        verify(store).seed(17, List.of("NASDAQ", "NYSE"), List.of("ENERGIA", "SALUD"));
    }

    @Test
    void invalidSeedOwnerCannotReachPersistenceOrOtherServices() {
        assertThatThrownBy(() -> service.seed(0, List.of("NYSE"), List.of(), TOKEN))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Usuario");
        verifyNoInteractions(store, remote);
    }

    private PreferenceUpdate update(List<String> markets, List<String> sectors) {
        return new PreferenceUpdate(markets, sectors, "MARKET", null, null, "America/Bogota", 0);
    }
}
