package co.edu.udistrital.acciones.m3catalogomercados.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m3catalogomercados.application.service.RestrictionService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/catalog/restrictions")
public class RestrictionController {
    private final RestrictionService service;
    public RestrictionController(RestrictionService service) { this.service = service; }
    @GetMapping public List<Map<String,Object>> list() { return service.list(); }
    @PostMapping public Map<String,Object> create(@Valid @RequestBody RestrictionService.Change request,
            @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Long actor) { return service.create(request, key, actor); }
    @DeleteMapping("/{id}") public Map<String,Object> cancel(@PathVariable UUID id, @AuthenticationPrincipal Long actor) { return service.cancel(id, actor); }
}
