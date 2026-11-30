package co.edu.udistrital.acciones.m9perfil.infrastructure.persistence;

import co.edu.udistrital.acciones.m9perfil.domain.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class ProfileStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ProfileStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc; this.mapper = mapper; this.clock = clock;
    }

    public ProfilePreferences get(long userId) {
        List<ProfilePreferences> rows = jdbc.query("SELECT * FROM profile_preferences WHERE user_id=?", (rs, index) ->
                new ProfilePreferences(rs.getLong("user_id"), decode(rs.getString("markets")), decode(rs.getString("sectors")),
                    rs.getString("default_order_type"), rs.getObject("daily_order_limit", Integer.class),
                    rs.getBigDecimal("second_otp_threshold"), rs.getString("zone_id"), rs.getLong("version"),
                    rs.getTimestamp("updated_at").toInstant()), userId);
        return rows.isEmpty() ? ProfilePreferences.initial(userId) : rows.getFirst();
    }

    @Transactional
    public ProfilePreferences save(long userId, PreferenceUpdate update) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(?)", userId);
        ProfilePreferences existing = get(userId);
        if (existing.version() != update.version()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Las preferencias cambiaron. Recárguelas antes de guardar.");
        jdbc.update("""
                INSERT INTO profile_preferences(user_id,markets,sectors,default_order_type,daily_order_limit,second_otp_threshold,zone_id,version,updated_at)
                VALUES (?,?::jsonb,?::jsonb,?,?,?,?,?,?)
                ON CONFLICT(user_id) DO UPDATE SET markets=EXCLUDED.markets,sectors=EXCLUDED.sectors,
                default_order_type=EXCLUDED.default_order_type,daily_order_limit=EXCLUDED.daily_order_limit,
                second_otp_threshold=EXCLUDED.second_otp_threshold,zone_id=EXCLUDED.zone_id,version=EXCLUDED.version,updated_at=EXCLUDED.updated_at
                """, userId, encode(update.markets()), encode(update.sectors()), update.defaultOrderType(),
                update.dailyOrderLimit(), update.secondOtpThreshold(), update.zoneId(), existing.version() + 1,
                Timestamp.from(clock.instant()));
        return get(userId);
    }

    @Transactional
    public ProfilePreferences seed(long userId, List<String> markets, List<String> sectors) {
        jdbc.update("""
                INSERT INTO profile_preferences(user_id,markets,sectors,default_order_type,zone_id,version,updated_at)
                VALUES (?,?::jsonb,?::jsonb,'MARKET','America/Bogota',1,?) ON CONFLICT(user_id) DO NOTHING
                """, userId, encode(markets), encode(sectors), Timestamp.from(clock.instant()));
        return get(userId);
    }

    private String encode(List<String> values) {
        try { return mapper.writeValueAsString(values); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("No fue posible serializar las preferencias.", ex); }
    }

    private List<String> decode(String value) {
        try { return mapper.readValue(value, new TypeReference<List<String>>() {}); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Las preferencias almacenadas son inválidas.", ex); }
    }
}
