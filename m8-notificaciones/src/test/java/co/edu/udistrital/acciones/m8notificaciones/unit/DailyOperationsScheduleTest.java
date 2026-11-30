package co.edu.udistrital.acciones.m8notificaciones.unit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import co.edu.udistrital.acciones.m8notificaciones.application.port.out.AvisosRepositoryPort;
import co.edu.udistrital.acciones.m8notificaciones.application.service.DailyOperationsService;
import co.edu.udistrital.acciones.m8notificaciones.application.service.NotificacionesService;
import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.out.ReporteDiarioClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class DailyOperationsScheduleTest {
    private final ReporteDiarioClient source = mock(ReporteDiarioClient.class);
    private final AvisosRepositoryPort repository = mock(AvisosRepositoryPort.class);
    private final NotificacionesService notifications = mock(NotificacionesService.class);
    private final JdbcTemplate sql = mock(JdbcTemplate.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    // At this UTC instant it is still November 29 in Bogota.
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T04:30:00Z"), ZoneOffset.UTC);

    @Test
    void aDisabledDailyJobCannotReadSourcesOrCreateNotifications() {
        service(false).scheduled();

        verifyNoInteractions(source, repository, notifications, sql, manager);
    }

    @Test
    void theEnabledJobUsesBogotaDatesAndContinuesAfterOneUnavailableDay() {
        var emptyPage = new ObjectMapper().createObjectNode();
        emptyPage.putArray("content");
        emptyPage.put("hasMore", false);
        emptyPage.put("nextAfterUserId", 0);
        when(source.page(any(LocalDate.class), eq(0L))).thenReturn(emptyPage);
        when(source.page(LocalDate.of(2026, 11, 26), 0L))
            .thenThrow(new AvisoException(503, "Fixture source unavailable"));

        service(true).scheduled();

        var order = inOrder(source);
        order.verify(source).page(LocalDate.of(2026, 11, 26), 0L);
        order.verify(source).page(LocalDate.of(2026, 11, 27), 0L);
        order.verify(source).page(LocalDate.of(2026, 11, 28), 0L);
        verifyNoMoreInteractions(source);
        verifyNoInteractions(repository, notifications, sql, manager);
    }

    private DailyOperationsService service(boolean enabled) {
        return new DailyOperationsService(source, repository, notifications, sql, manager, clock, enabled);
    }
}
