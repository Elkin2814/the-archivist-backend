package com.thearchivist.api.account.domain.models;

/**
 * Error de cuentas con un código estable que el front puede traducir. El mensaje es para personas y nunca revela si
 * un correo tiene cuenta.
 */
public class AccountException extends RuntimeException {

    public enum Code {
        INVALID_INPUT, WEAK_PASSWORD, INVALID_CREDENTIALS, EMAIL_NOT_VERIFIED, LOCKED, RATE_LIMITED,
        INVALID_TOKEN, UNAUTHENTICATED, FORBIDDEN, PAYMENTS_DISABLED, NOT_FOUND
    }

    private final Code code;

    public AccountException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
