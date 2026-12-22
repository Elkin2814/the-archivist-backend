package com.thearchivist.api.account.infrastructure.controllers;

import com.thearchivist.api.account.domain.models.AccountException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores de cuentas como ProblemDetail con un {@code code} estable que el front traduce. */
@RestControllerAdvice(basePackages = "com.thearchivist.api.account")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AccountExceptionHandler {

    @ExceptionHandler(AccountException.class)
    public ProblemDetail handle(AccountException ex) {
        HttpStatus status = switch (ex.code()) {
            case INVALID_INPUT, WEAK_PASSWORD, INVALID_TOKEN -> HttpStatus.BAD_REQUEST;
            case INVALID_CREDENTIALS, UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
            case EMAIL_NOT_VERIFIED, FORBIDDEN -> HttpStatus.FORBIDDEN;
            case LOCKED, RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case PAYMENTS_DISABLED -> HttpStatus.SERVICE_UNAVAILABLE;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("code", ex.code().name());
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail unreadable(HttpMessageNotReadableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Solicitud inválida.");
        problem.setProperty("code", AccountException.Code.INVALID_INPUT.name());
        return problem;
    }
}
