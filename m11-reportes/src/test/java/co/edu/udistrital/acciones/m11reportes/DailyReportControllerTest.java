package co.edu.udistrital.acciones.m11reportes;

import co.edu.udistrital.acciones.m11reportes.application.ReportService;
import co.edu.udistrital.acciones.m11reportes.domain.Execution;
import co.edu.udistrital.acciones.m11reportes.domain.ReportPeriod;
import co.edu.udistrital.acciones.m11reportes.infrastructure.config.ApiErrors;
import co.edu.udistrital.acciones.m11reportes.infrastructure.config.ReportMvcConfiguration;
import co.edu.udistrital.acciones.m11reportes.infrastructure.config.SecurityConfiguration;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.RemoteClient;
import co.edu.udistrital.acciones.m11reportes.infrastructure.http.ReportingSource;
import co.edu.udistrital.acciones.m11reportes.infrastructure.rest.DailyReportController;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.CurrentUserGuard;
import co.edu.udistrital.acciones.m11reportes.infrastructure.security.JwtTokens;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = DailyReportController.class,
        properties = "app.jwt-secret=daily-report-tests-at-least-thirty-two-bytes")
@Import({SecurityConfiguration.class, JwtTokens.class, ApiErrors.class, ReportService.class,
        ReportMvcConfiguration.class, CurrentUserGuard.class})
class DailyReportControllerTest {
    private static final String SECRET = "daily-report-tests-at-least-thirty-two-bytes";
    // UTC has advanced to December, but the reporting calendar in Bogota is still November 30.
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneOffset.UTC);
    private static final String ENDPOINT = "/internal/reports/daily";

    @Autowired MockMvc mvc;
    @MockBean ReportingSource source;
    @MockBean RemoteClient remote;
    @MockBean Clock clock;

    @BeforeEach
    void fixedReportingCalendar() {
        when(clock.instant()).thenReturn(FIXED.instant());
        when(clock.withZone(any())).thenAnswer(invocation -> FIXED.withZone(invocation.getArgument(0)));
    }

    @Test
    void authenticationIsRequiredBeforeReadingTheSource() throws Exception {
        mvc.perform(get(ENDPOINT).param("date", "2026-11-29")).andExpect(status().isUnauthorized());
        verifyNoInteractions(source, remote);
    }

    @ParameterizedTest
    @MethodSource("unauthorizedCallers")
    void onlyTheExactNotificationServiceCanReadAllUsers(long id, String issuer, List<String> roles) throws Exception {
        mvc.perform(get(ENDPOINT).param("date", "2026-11-29")
                .header("Authorization", "Bearer " + token(id, issuer, roles)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(source, remote);
    }

    static Stream<Arguments> unauthorizedCallers() {
        return Stream.of(
                Arguments.of(7L, "m8-notificaciones", List.of("SISTEMA")),
                Arguments.of(900000008L, "m11-reportes", List.of("SISTEMA")),
                Arguments.of(900000008L, null, List.of("SISTEMA")),
                Arguments.of(900000008L, "m8-notificaciones", List.of("INVERSIONISTA")),
                Arguments.of(900000008L, "m8-notificaciones", List.of("SISTEMA", "ADMINISTRADOR")));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-11-30, 0, 100",
            "2026-12-01, 0, 100",
            "2026-11-22, 0, 100",
            "2026-11-29, -1, 100",
            "2026-11-29, 0, 0",
            "2026-11-29, 0, 101"
    })
    void rejectsOpenDaysExpiredDaysAndInvalidPagination(String date, String after, String size) throws Exception {
        mvc.perform(get(ENDPOINT).param("date", date).param("afterUserId", after).param("size", size)
                .header("Authorization", serviceAuthorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Periodo o paginación inválidos"));
        verifyNoInteractions(source, remote);
    }

    @Test
    void malformedDateIsAClientErrorAndDoesNotQueryTheSource() throws Exception {
        mvc.perform(get(ENDPOINT).param("date", "invalid-date").header("Authorization", serviceAuthorization()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(source, remote);
    }

    @ParameterizedTest
    @CsvSource({"2026-11-23, 0, 1", "2026-11-29, 9223372036854775807, 100"})
    void acceptsClosedDayAndPaginationBoundariesUsingBogotaMidnights(String date, long after, int size) throws Exception {
        when(source.transactions(isNull(), any())).thenReturn(new ReportingSource.SourceRows(List.of(), 17));
        mvc.perform(get(ENDPOINT).param("date", date).param("afterUserId", Long.toString(after))
                .param("size", Integer.toString(size)).header("Authorization", serviceAuthorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.nextAfterUserId").value(after))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.snapshotId").value(17));
        var period = ArgumentCaptor.forClass(ReportPeriod.class);
        verify(source).transactions(isNull(), period.capture());
        assertThat(period.getValue().fromInclusive()).isEqualTo(Instant.parse(date + "T05:00:00Z"));
        assertThat(period.getValue().toExclusive()).isEqualTo(
                Instant.parse(LocalDate.parse(date).plusDays(1) + "T05:00:00Z"));
        verifyNoInteractions(remote);
    }

    @Test
    void pagesByOwnerAndSortsEntriesWithoutChangingMoneyOrPublicReferences() throws Exception {
        when(source.transactions(isNull(), any())).thenReturn(new ReportingSource.SourceRows(List.of(
                execution(30, 7, "2026-11-29T19:00:00Z"),
                execution(1, 3, "2026-11-29T15:00:00Z"),
                execution(12, 7, "2026-11-29T15:00:00Z"),
                execution(50, 9, "2026-11-29T15:00:00Z"),
                execution(11, 7, "2026-11-29T15:00:00Z")), 99));

        mvc.perform(get(ENDPOINT).param("date", "2026-11-29").param("afterUserId", "3").param("size", "1")
                .header("Authorization", serviceAuthorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].userId").value(7))
                .andExpect(jsonPath("$.content[0].date").value("2026-11-29"))
                .andExpect(jsonPath("$.content[0].currency").value("USD"))
                .andExpect(jsonPath("$.content[0].operations").value(3))
                .andExpect(jsonPath("$.content[0].gross").value(60.00))
                .andExpect(jsonPath("$.content[0].commissions").value(1.20))
                .andExpect(jsonPath("$.content[0].entries.length()").value(3))
                .andExpect(jsonPath("$.content[0].entries[0].orderId").value(1011))
                .andExpect(jsonPath("$.content[0].entries[1].orderId").value(1012))
                .andExpect(jsonPath("$.content[0].entries[2].orderId").value(1030))
                .andExpect(jsonPath("$.content[0].entries[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$.content[0].entries[0].side").value("COMPRA"))
                .andExpect(jsonPath("$.content[0].entries[0].quantity").value(2))
                .andExpect(jsonPath("$.content[0].entries[0].price").value(10.00))
                .andExpect(jsonPath("$.content[0].entries[0].commission").value(0.40))
                .andExpect(jsonPath("$.content[0].entries[0].orderPublicId").value(orderPublicId(11).toString()))
                .andExpect(jsonPath("$.nextAfterUserId").value(7))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.snapshotId").value(99));
        verifyNoInteractions(remote);
    }

    @Test
    void capsDetailedEntriesAtTenButTotalsIncludeEveryExecution() throws Exception {
        var rows = IntStream.rangeClosed(1, 12).mapToObj(index -> execution(13L - index, 7,
                Instant.parse("2026-11-29T15:00:00Z").plusSeconds(13L - index).toString())).toList();
        when(source.transactions(isNull(), any())).thenReturn(new ReportingSource.SourceRows(rows, 55));

        mvc.perform(get(ENDPOINT).param("date", "2026-11-29").header("Authorization", serviceAuthorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].operations").value(12))
                .andExpect(jsonPath("$.content[0].gross").value(240.00))
                .andExpect(jsonPath("$.content[0].commissions").value(4.80))
                .andExpect(jsonPath("$.content[0].entries.length()").value(10))
                .andExpect(jsonPath("$.content[0].entries[0].orderId").value(1001))
                .andExpect(jsonPath("$.content[0].entries[9].orderId").value(1010))
                .andExpect(jsonPath("$.nextAfterUserId").value(7))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.snapshotId").value(55));
    }

    @Test
    void sourceOutageReturns503InsteadOfInventingAnEmptySummary() throws Exception {
        when(source.transactions(isNull(), any())).thenThrow(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Origen temporalmente no disponible."));
        mvc.perform(get(ENDPOINT).param("date", "2026-11-29").header("Authorization", serviceAuthorization()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Origen temporalmente no disponible."))
                .andExpect(jsonPath("$.content").doesNotExist());
        verifyNoInteractions(remote);
    }

    private String serviceAuthorization() {
        return "Bearer " + token(900000008L, "m8-notificaciones", List.of("SISTEMA"));
    }

    private String token(long id, String issuer, List<String> roles) {
        return Jwts.builder().subject(Long.toString(id)).issuer(issuer).claim("roles", roles)
                .expiration(Date.from(FIXED.instant().plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private Execution execution(long id, long userId, String at) {
        return new Execution(id, 1000 + id, userId, "AAPL", "COMPRA", 2,
                new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("0.40"),
                new BigDecimal("20.40"), Instant.parse(at), "NASDAQ", "TECHNOLOGY", "NASDAQ", null,
                UUID.fromString("019b0000-0000-7000-8000-" + String.format("%012x", id)), orderPublicId(id));
    }

    private UUID orderPublicId(long id) {
        return UUID.fromString("019b0000-0000-7001-8000-" + String.format("%012x", id));
    }
}
