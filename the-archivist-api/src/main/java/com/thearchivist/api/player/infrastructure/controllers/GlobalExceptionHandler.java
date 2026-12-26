package com.thearchivist.api.player.infrastructure.controllers;

import com.thearchivist.api.config.ComputeGate;
import com.thearchivist.api.player.domain.exceptions.HaloApiUnavailableException;
import com.thearchivist.api.player.domain.exceptions.PlayerNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(PlayerNotFoundException.class)
    public ProblemDetail handlePlayerNotFound(PlayerNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Jugador no encontrado");
        return problem;
    }

    /** Parámetros incoherentes (por ejemplo, un rango mínimo mayor que el máximo). */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setTitle("Parámetros inválidos");
        return problem;
    }

    /** Demasiada gente pidiendo cálculos a la vez, o sin conexiones libres: es pasajero, no un error del programa. */
    @ExceptionHandler({ComputeGate.BusyException.class, CannotCreateTransactionException.class, CannotGetJdbcConnectionException.class})
    public ResponseEntity<ProblemDetail> handleBusy(Exception ex) {
        log.warn("Servidor ocupado: {}", ex.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Hay muchas consultas en este momento. Intenta de nuevo en unos segundos.");
        problem.setTitle("Servidor ocupado");
        problem.setProperty("reason", "busy");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "5").body(problem);
    }

    @ExceptionHandler(HaloApiUnavailableException.class)
    public ProblemDetail handleHaloUnavailable(HaloApiUnavailableException ex) {
        // El detalle técnico (llave inválida, límite, etc.) queda en el log, no en la respuesta.
        log.error("Halo API no disponible ({}): {}", ex.reason().code(), ex.getMessage(), ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                "El servicio de datos de Halo no está disponible por ahora. Intenta de nuevo más tarde.");
        problem.setTitle("Halo API no disponible");
        // Solo un código grueso (no_key, key_rejected, rate_limited, network, upstream): sirve para diagnosticar sin filtrar nada.
        problem.setProperty("reason", ex.reason().code());
        return problem;
    }
}
