package co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.out;

import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;

import com.fasterxml.jackson.databind.JsonNode;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

@Component
public class ReporteDiarioClient {
    private final RestClient http;
    private final javax.crypto.SecretKey key;
    private final Clock clock;

    public ReporteDiarioClient(
            @Value("${app.services.m11}") String url,
            @Value("${app.jwt.secret}") String secret,
            Clock clock) {
        this.clock = clock;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public JsonNode page(LocalDate date, long afterUserId) {
        Instant now = clock.instant();
        String token =
                Jwts.builder()
                        .subject("900000008")
                        .issuer("m8-notificaciones")
                        .claim("roles", List.of("SISTEMA"))
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(60)))
                        .signWith(key)
                        .compact();
        try {
            JsonNode data =
                    http.get()
                            .uri(
                                    uri ->
                                            uri.path("/internal/reports/daily")
                                                    .queryParam("date", date)
                                                    .queryParam("afterUserId", afterUserId)
                                                    .queryParam("size", 100)
                                                    .build())
                            .headers(headers -> headers.setBearerAuth(token))
                            .retrieve()
                            .body(JsonNode.class);
            if (data == null
                    || !data.path("content").isArray()
                    || data.path("content").size() > 100
                    || !data.path("hasMore").isBoolean()
                    || !data.path("nextAfterUserId").isIntegralNumber()
                    || !data.path("nextAfterUserId").canConvertToLong()) throw unavailable();
            return data;
        } catch (org.springframework.web.client.RestClientException invalid) {
            throw unavailable();
        }
    }

    private AvisoException unavailable() {
        return new AvisoException(503, "Reporte diario no disponible en el origen.");
    }
}
