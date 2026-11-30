package co.edu.udistrital.acciones.m8notificaciones.unit;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.adapter.out.ResendCorreoAdapter;
import co.edu.udistrital.acciones.m8notificaciones.domain.Correo;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.Test;
import java.util.UUID;

class ResendReadKeyTest {
    @Test void readCredentialIsUsedOnlyForMessageIdLookupAndLegacyConstructorStillWorks() {
        var server=new WireMockServer(options().dynamicPort());server.start();
        try {
            server.stubFor(post(urlEqualTo("/emails")).willReturn(okJson("{\"id\":\"provider-fixture\"}")));
            server.stubFor(get(urlEqualTo("/emails/provider-fixture")).willReturn(okJson("{\"message_id\":\"<root@example.test>\"}")));
            var adapter=new ResendCorreoAdapter(server.baseUrl(),"send-fixture","noreply@example.test","read-fixture");
            assertThat(adapter.enviar(UUID.randomUUID(),new Correo(7,"fixture@example.test","Fixture","<p>Fixture</p>"))).isEqualTo("provider-fixture");
            assertThat(adapter.messageId("provider-fixture")).isEqualTo("<root@example.test>");
            server.verify(1,postRequestedFor(urlEqualTo("/emails")).withHeader("Authorization",equalTo("Bearer send-fixture")));
            server.verify(1,getRequestedFor(urlEqualTo("/emails/provider-fixture")).withHeader("Authorization",equalTo("Bearer read-fixture")));
            new ResendCorreoAdapter(server.baseUrl(),"send-fixture","noreply@example.test").messageId("provider-fixture");
            server.verify(1,getRequestedFor(urlEqualTo("/emails/provider-fixture")).withHeader("Authorization",equalTo("Bearer send-fixture")));
        } finally { server.stop(); }
    }
}
