package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.config;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.DatosMercadoNoDisponiblesException;
import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.OrdenAjenaException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.lang.NonNull;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            @NonNull MethodArgumentNotValidException ex,
            @NonNull HttpHeaders headers,
            @NonNull HttpStatusCode status,
            @NonNull WebRequest request) {
        String detalle =
                ex.getBindingResult().getFieldErrors().stream()
                        .map(error -> error.getField() + ": " + error.getDefaultMessage())
                        .collect(Collectors.joining("; "));
        return responder(HttpStatus.BAD_REQUEST, detalle, request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> handleIllegalArgument(
            IllegalArgumentException ex, WebRequest request) {
        return responder(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    @ExceptionHandler(DatosMercadoNoDisponiblesException.class)
    public ResponseEntity<Object> handleDatosMercadoNoDisponibles(
            DatosMercadoNoDisponiblesException ex, WebRequest request) {
        return responder(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), request);
    }

    @ExceptionHandler(OrdenAjenaException.class)
    public ResponseEntity<Object> handleOrdenAjena(OrdenAjenaException ex, WebRequest request) {
        return responder(HttpStatus.FORBIDDEN, ex.getMessage(), request);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Object> handleIllegalState(IllegalStateException ex, WebRequest request) {
        return responder(HttpStatus.CONFLICT, ex.getMessage(), request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrity(
            DataIntegrityViolationException ex, WebRequest request) {
        return responder(HttpStatus.CONFLICT, "Conflicto de integridad en base de datos", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleGeneral(Exception ex, WebRequest request) {
        log.error("Error no controlado en M5", ex);
        return responder(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno del servidor", request);
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Object> handlePublicReference(
            org.springframework.web.server.ResponseStatusException ex, WebRequest request) {
        return responder(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getReason() == null ? "Solicitud rechazada" : ex.getReason(), request);
    }

    private ResponseEntity<Object> responder(
            HttpStatus estado, String mensaje, WebRequest request) {
        String ruta =
                request instanceof ServletWebRequest servlet
                        ? servlet.getRequest().getRequestURI()
                        : "";
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(estado,
                co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.publicid.PublicOrderIds.publicText(mensaje));
        problem.setType(URI.create("urn:problem-type:" + estado.value()));
        problem.setTitle(estado.getReasonPhrase());
        problem.setInstance(URI.create(ruta));
        return ResponseEntity.status(estado)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
