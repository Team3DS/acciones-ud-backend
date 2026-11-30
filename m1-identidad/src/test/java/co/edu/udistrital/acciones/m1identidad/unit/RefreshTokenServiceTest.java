package co.edu.udistrital.acciones.m1identidad.unit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import co.edu.udistrital.acciones.m1identidad.infrastructure.service.RefreshTokenService;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

class RefreshTokenServiceTest {
    @Test
    void invalidIdentityOrTokenDoesNotCreateSession() {
        var redis = mock(StringRedisTemplate.class);
        var service = new RefreshTokenService(redis);
        assertThatThrownBy(() -> service.store(null, "token"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.store(-1L, "token"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.store(7L, " "))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(redis);
    }

    @Test
    void failureToStartAtomicSessionIsNotReportedAsSuccess() {
        var service = new RefreshTokenService(mock(StringRedisTemplate.class));
        assertThatThrownBy(() -> service.store(7L, "token"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void revokeRemovesRefreshAndSidTogether() {
        var redis = mock(StringRedisTemplate.class);
        var service = new RefreshTokenService(redis);
        service.revoke(7L);
        verify(redis).delete(List.of("refresh:7", "session:{7}:sid"));
    }
}
