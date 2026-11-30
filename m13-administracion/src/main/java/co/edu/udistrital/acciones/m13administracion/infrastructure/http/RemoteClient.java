package co.edu.udistrital.acciones.m13administracion.infrastructure.http;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
@Component
public class RemoteClient {
    private final RestClient client;
    public RemoteClient() {
        var factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build()); factory.setReadTimeout(java.time.Duration.ofSeconds(5));
        client = RestClient.builder().requestFactory(factory).build();
    }
    public JsonNode get(String base, String path, String token, Map<String, ?> params) { return request(HttpMethod.GET, base, path, token, params, null, null); }
    public JsonNode request(HttpMethod method, String base, String path, String token, Map<String, ?> params, Object body, String key) {
        var uri = UriComponentsBuilder.fromHttpUrl(base).path(path);
        params.forEach((name,value) -> { if (value != null) uri.queryParam(name, value); });
        try {
            var request = client.method(method).uri(uri.build().encode().toUri()).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).accept(MediaType.APPLICATION_JSON);
            if (key != null) request.header("Idempotency-Key", key);
            if (body != null) request.contentType(MediaType.APPLICATION_JSON).body(body);
            return request.retrieve().body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code >= 400 && code < 500) throw new ResponseStatusException(HttpStatusCode.valueOf(code), "El servicio propietario rechazó la solicitud.");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "La fuente de datos no está disponible.");
        } catch (RestClientException ex) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No fue posible consultar la fuente de datos."); }
    }
}
