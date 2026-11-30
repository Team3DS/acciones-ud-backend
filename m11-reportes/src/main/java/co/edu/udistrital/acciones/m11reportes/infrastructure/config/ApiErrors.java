package co.edu.udistrital.acciones.m11reportes.infrastructure.config;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(ResponseStatusException.class) public ProblemDetail status(ResponseStatusException ex) { return ProblemDetail.forStatusAndDetail(ex.getStatusCode(), ex.getReason() == null ? "Solicitud rechazada." : ex.getReason()); }
    @ExceptionHandler({IllegalArgumentException.class, java.time.DateTimeException.class, MethodArgumentNotValidException.class}) public ProblemDetail invalid(Exception ex) { return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex instanceof IllegalArgumentException || ex instanceof java.time.DateTimeException ? ex.getMessage() : "Revise los campos de la solicitud."); }
    @ExceptionHandler(DataAccessException.class) public ProblemDetail database(DataAccessException ex) { return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "La persistencia no está disponible. Reintente más tarde."); }
}
