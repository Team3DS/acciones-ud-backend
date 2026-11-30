package co.edu.udistrital.acciones.m5ordenesejecucion.infrastructure.adapter.in.rest;

import co.edu.udistrital.acciones.m5ordenesejecucion.application.exception.ProteccionOrdenException;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ProteccionOrdenExceptionHandler {
    @ExceptionHandler(ProteccionOrdenException.class)
    public ResponseEntity<ProblemDetail> handle(ProteccionOrdenException error) {
        ProblemDetail body =
                ProblemDetail.forStatusAndDetail(
                        org.springframework.http.HttpStatusCode.valueOf(error.status()),
                        error.getMessage());
        body.setProperty("code", error.code());
        if (error.challengeId() != null) {
            body.setProperty("challengeId", error.challengeId());
            body.setProperty("expiresAt", error.expiresAt());
            body.setProperty("clientOrderId", error.clientOrderId());
        }
        return ResponseEntity.status(error.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }
}
