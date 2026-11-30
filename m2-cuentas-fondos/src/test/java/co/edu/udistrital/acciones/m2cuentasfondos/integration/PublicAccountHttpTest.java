package co.edu.udistrital.acciones.m2cuentasfondos.integration;

import co.edu.udistrital.acciones.m2cuentasfondos.support.TokenTestFactory;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import static org.assertj.core.api.Assertions.*;

class PublicAccountHttpTest extends AbstractIntegrationTest {
    private HttpHeaders headers(long user) {
        var headers = new HttpHeaders(); headers.setBearerAuth(TokenTestFactory.token(user,"INVERSIONISTA"));
        headers.setContentType(MediaType.APPLICATION_JSON); return headers;
    }

    @Test void publicIdentifiersAreStableAndForeignNumericOrMalformedReferencesCannotReadALedger() {
        var headers = headers(27901); headers.set("Idempotency-Key","public-account-http-27901");
        var funding = new HttpEntity<>(Map.of("amount",123.45),headers);
        var created = rest.postForEntity("/api/v1/funds/deposits",funding,Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var body = created.getBody();
        UUID account = UUID.fromString((String)body.get("accountId"));
        UUID movement = UUID.fromString((String)body.get("movementId"));
        assertThat(account.version()).isEqualTo(7); assertThat(movement.version()).isEqualTo(7);
        assertThat(body).doesNotContainKeys("userId","cuentaId","idempotencyKey");
        var repeated = rest.postForEntity("/api/v1/funds/deposits",funding,Map.class);
        var financialFields = new java.util.HashMap<>(body); financialFields.remove("createdAt");
        assertThat(repeated.getBody()).containsAllEntriesOf(financialFields);
        // PostgreSQL rounds persisted instants to microseconds; financial fields and IDs remain exact.
        assertThat(java.time.Instant.parse((String)repeated.getBody().get("createdAt")))
                .isCloseTo(java.time.Instant.parse((String)body.get("createdAt")),within(1,java.time.temporal.ChronoUnit.MICROS));
        var own = new HttpEntity<>(headers(27901));
        var balance = rest.exchange("/api/v1/accounts/me/balance",HttpMethod.GET,own,Map.class);
        assertThat(balance.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(balance.getBody()).containsEntry("accountId",account.toString()).doesNotContainKey("userId");
        var canonical = rest.exchange("/api/v1/accounts/"+account+"/balance",HttpMethod.GET,own,Map.class);
        assertThat(canonical.getBody()).isEqualTo(balance.getBody());
        for(String reference : new String[]{account.toString(),"27901","invalid","00000000-0000-4000-8000-000000000000"}) {
            var foreign = rest.exchange("/api/v1/accounts/"+reference+"/balance",HttpMethod.GET,new HttpEntity<>(headers(27902)),Map.class);
            assertThat(foreign.getStatusCode()).as(reference).isEqualTo(HttpStatus.NOT_FOUND);
        }
        var numericOwn = rest.exchange("/api/v1/accounts/27901/balance",HttpMethod.GET,own,Map.class);
        assertThat(numericOwn.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        var movements = rest.exchange("/api/v1/accounts/me/movements",HttpMethod.GET,own,String.class);
        assertThat(movements.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(movements.getBody()).contains(movement.toString()).doesNotContain("\"userId\"","\"reference\"","idempotencyKey");
        var after = rest.exchange("/api/v1/accounts/me/balance",HttpMethod.GET,own,Map.class);
        assertThat(after.getBody()).isEqualTo(balance.getBody());
    }

    @Test void readingAnAccountThatDoesNotExistDoesNotCreateOneOrInventAnIdentifier() {
        var result = rest.exchange("/api/v1/accounts/me/balance",HttpMethod.GET,new HttpEntity<>(headers(27903)),Map.class);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsKey("accountId").containsEntry("accountId",null).doesNotContainKey("userId");
    }
}
