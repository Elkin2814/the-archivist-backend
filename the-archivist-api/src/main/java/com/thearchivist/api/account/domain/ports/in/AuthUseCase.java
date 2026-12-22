package com.thearchivist.api.account.domain.ports.in;

import com.thearchivist.api.account.domain.ports.in.AccountViews.LoginResult;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;

import java.util.Optional;
import java.util.UUID;

/**
 * Registro e inicio de sesión. Ninguna respuesta revela si un correo tiene cuenta: el registro y la recuperación
 * siempre responden igual y el aviso llega por correo.
 */
public interface AuthUseCase {

    /** Crea la cuenta sin verificar y envía el enlace; si el correo ya existe, avisa por correo a su dueño. */
    void register(String email, String password, String locale);

    LoginResult login(String email, String password, String userAgent);

    Optional<Resolved> resolve(String token, String userAgent);

    void logout(String token);

    /** Verifica el correo con el enlace y deja la sesión iniciada. */
    LoginResult verifyEmail(String token, String userAgent);

    void resendVerification(UUID accountId);

    void forgotPassword(String email);

    /** Cambia la contraseña con el enlace del correo y cierra todas las sesiones. */
    void resetPassword(String token, String newPassword);
}
