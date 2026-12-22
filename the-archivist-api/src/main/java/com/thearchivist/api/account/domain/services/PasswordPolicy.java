package com.thearchivist.api.account.domain.services;

import com.thearchivist.api.account.domain.models.AccountException;

import java.util.Locale;
import java.util.Set;

/**
 * Reglas de contraseña (siguiendo NIST 800-63B): largo mínimo de 10, máximo de 128, sin reglas de "mayúscula y símbolo"
 * que solo empujan a contraseñas predecibles; se rechazan las más comunes y las que contienen el correo.
 */
public final class PasswordPolicy {

    public static final int MIN = 10;
    public static final int MAX = 128;

    private static final Set<String> COMMON = Set.of(
            "1234567890", "12345678910", "0123456789", "qwertyuiop", "password12", "password123", "contraseña",
            "contrasena", "contrasena1", "iloveyou12", "haloreach1", "halowars2!", "halowars22", "abcdefghij",
            "1q2w3e4r5t", "qwerty1234", "aaaaaaaaaa", "1111111111", "administrador", "masterchief");

    private PasswordPolicy() {}

    public static void check(String password, String email) {
        if (password == null || password.length() < MIN) {
            throw new AccountException(AccountException.Code.WEAK_PASSWORD,
                    "La contraseña debe tener al menos " + MIN + " caracteres.");
        }
        if (password.length() > MAX) {
            throw new AccountException(AccountException.Code.WEAK_PASSWORD,
                    "La contraseña no puede pasar de " + MAX + " caracteres.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || lower.chars().distinct().count() < 4) {
            throw new AccountException(AccountException.Code.WEAK_PASSWORD,
                    "Esa contraseña es demasiado común. Usa una frase o combinación más larga.");
        }
        if (email != null) {
            String local = email.toLowerCase(Locale.ROOT).split("@", 2)[0];
            if (local.length() >= 4 && lower.contains(local)) {
                throw new AccountException(AccountException.Code.WEAK_PASSWORD,
                        "La contraseña no debe contener tu correo.");
            }
        }
    }
}
