package com.thearchivist.api.account.application.services;

import com.thearchivist.api.account.domain.models.Plan;

import java.time.Duration;
import java.util.List;

/**
 * Parámetros de cuentas y pagos (salen de application.properties, ver AccountConfig).
 *
 * @param baseUrl            dirección pública del frontend, para los enlaces de los correos
 * @param sessionTtl         cuánto dura una sesión sin usarse antes de vencer
 * @param rotateAfter        cada cuánto se cambia el token de una sesión en uso
 * @param reuseGrace         margen en que un token recién rotado aún vale (peticiones simultáneas)
 * @param maxFailures        intentos fallidos seguidos antes de bloquear la cuenta
 * @param lockDuration       duración del bloqueo
 * @param verifyTtl          vigencia del enlace de verificación
 * @param resetTtl           vigencia del enlace para recuperar la contraseña
 * @param maxMailsPerHour    enlaces del mismo tipo por cuenta y hora (no saturar el correo de nadie)
 */
public record AccountSettings(String baseUrl, Duration sessionTtl, Duration rotateAfter, Duration reuseGrace,
                              int maxFailures, Duration lockDuration, Duration verifyTtl, Duration resetTtl,
                              int maxMailsPerHour, List<Plan> plans) {

    public static AccountSettings defaults(String baseUrl, List<Plan> plans) {
        return new AccountSettings(baseUrl, Duration.ofDays(30), Duration.ofHours(24), Duration.ofSeconds(60), 5,
                Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofMinutes(30), 3, plans);
    }
}
