package co.edu.udistrital.acciones.m1identidad.infrastructure.adapter.out;

import co.edu.udistrital.acciones.m1identidad.infrastructure.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
@EnableScheduling
public class RegistrationProfileOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(RegistrationProfileOutbox.class);
    private static final String TYPE = "m1.perfil.inicializado";
    private final JdbcTemplate sql;
    private final ObjectMapper json;
    private final JwtService jwt;
    private final TransactionTemplate transactions;
    private final RestClient profile;
    private final RestClient catalog;

    public RegistrationProfileOutbox(JdbcTemplate sql, ObjectMapper json, JwtService jwt,
            PlatformTransactionManager manager, @Value("${app.profile-url:http://m9-perfil:8089}") String url,
            @Value("${app.catalog-url:http://m3-catalogo-mercados:8083}") String catalogUrl) {
        this.sql = sql;
        this.json = json;
        this.jwt = jwt;
        this.transactions = new TransactionTemplate(manager);
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        this.profile = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.catalog = RestClient.builder().baseUrl(catalogUrl).requestFactory(factory).build();
    }

    public void validateInterests(Set<String> sectors) {
        if (sectors == null || sectors.isEmpty()) return;
        com.fasterxml.jackson.databind.JsonNode data;
        try {
            data = catalog.get().uri("/api/v1/instruments/sectors")
                    .headers(headers -> headers.setBearerAuth(jwt.profileServiceToken()))
                    .retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        } catch (org.springframework.web.client.RestClientException unavailable) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudieron validar los sectores de interés. Intenta nuevamente.");
        }
        if (data == null || !data.isArray()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
        java.util.Set<String> allowed = new java.util.HashSet<>();
        data.forEach(sector -> { if (sector.path("code").isTextual()) allowed.add(sector.path("code").asText()); });
        if (!allowed.containsAll(sectors)) throw new IllegalArgumentException("Hay sectores que no existen en el catálogo.");
    }

    public void enqueue(Long userId, Set<String> markets, Set<String> sectors) {
        try {
            String body = json.writeValueAsString(Map.of("userId", userId,
                    "markets", markets == null ? Set.of() : markets,
                    "sectors", sectors == null ? Set.of() : sectors));
            sql.update("""
                    insert into outbox_evento(id,tipo_agregado,agregado_id,tipo_evento,carga,creado_en,intentos)
                    values (?, 'User', ?, ?, cast(? as jsonb), ?, 0)
                    """, UUID.randomUUID(), userId.toString(), TYPE, body, Timestamp.from(Instant.now()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalArgumentException("No se pudieron guardar los intereses de registro");
        }
    }

    @Scheduled(fixedDelayString = "${app.profile-outbox.delay-ms:10000}")
    public void dispatch() {
        try {
            transactions.executeWithoutResult(status -> {
                var pending = sql.query("""
                        select id,carga::text from outbox_evento where tipo_evento=?
                        and publicado_en is null and coalesce(ultimo_error,'')<>'PROFILE_REJECTED'
                        order by creado_en limit 10 for update skip locked
                        """, (row, index) -> new Pending(row.getObject(1, UUID.class), row.getString(2)), TYPE);
                for (Pending event : pending) {
                    try {
                        var payload = json.readTree(event.body());
                        profile.post().uri("/internal/profile/{id}/seed", payload.path("userId").asLong())
                                .headers(headers -> headers.setBearerAuth(jwt.profileServiceToken()))
                                .body(Map.of("markets", payload.path("markets"), "sectors", payload.path("sectors")))
                                .retrieve().toBodilessEntity();
                        sql.update("update outbox_evento set publicado_en=now(),ultimo_error=null,intentos=intentos+1 where id=?", event.id());
                    } catch (org.springframework.web.client.HttpClientErrorException rejected) {
                        String code = rejected.getStatusCode().value() == 429 ? "PROFILE_UNAVAILABLE" : "PROFILE_REJECTED";
                        sql.update("update outbox_evento set ultimo_error=?,intentos=intentos+1 where id=?", code, event.id());
                    } catch (Exception unavailable) {
                        sql.update("update outbox_evento set ultimo_error='PROFILE_UNAVAILABLE',intentos=intentos+1 where id=?", event.id());
                    }
                }
            });
        } catch (RuntimeException unavailable) { LOG.warn("registration_profile_outbox_unavailable"); }
    }

    private record Pending(UUID id, String body) {
        @Override
        public String toString() { return "Pending[redacted]"; }
    }
}
