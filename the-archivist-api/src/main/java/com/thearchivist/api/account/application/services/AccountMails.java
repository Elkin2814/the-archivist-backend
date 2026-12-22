package com.thearchivist.api.account.application.services;

/** Textos de los correos, en español o inglés según el idioma de la cuenta. Solo texto plano, sin seguimiento. */
final class AccountMails {

    record Mail(String subject, String body) {}

    private AccountMails() {}

    private static boolean en(String locale) {
        return "en".equalsIgnoreCase(locale);
    }

    static Mail verify(String locale, String link, long hours) {
        return en(locale)
                ? new Mail("Confirm your email · The Archivist",
                "Welcome to The Archivist!\n\nConfirm your email to activate your account:\n" + link
                        + "\n\nThe link expires in " + hours + " hours. If you did not create an account, ignore this email.")
                : new Mail("Confirma tu correo · The Archivist",
                "¡Bienvenido a The Archivist!\n\nConfirma tu correo para activar tu cuenta:\n" + link
                        + "\n\nEl enlace vence en " + hours + " horas. Si no creaste una cuenta, ignora este correo.");
    }

    static Mail alreadyRegistered(String locale, String loginLink, String resetLink) {
        return en(locale)
                ? new Mail("Someone tried to sign up with your email · The Archivist",
                "Someone tried to create an account on The Archivist with this email, but you already have one.\n\n"
                        + "Sign in: " + loginLink + "\nForgot your password? " + resetLink
                        + "\n\nIf it was not you, you can ignore this email; your account is unchanged.")
                : new Mail("Intentaron registrarse con tu correo · The Archivist",
                "Alguien intentó crear una cuenta en The Archivist con este correo, pero ya tienes una.\n\n"
                        + "Iniciar sesión: " + loginLink + "\n¿Olvidaste tu contraseña? " + resetLink
                        + "\n\nSi no fuiste tú, puedes ignorar este correo; tu cuenta no cambió.");
    }

    static Mail reset(String locale, String link, long minutes) {
        return en(locale)
                ? new Mail("Reset your password · The Archivist",
                "We received a request to reset your password:\n" + link + "\n\nThe link expires in " + minutes
                        + " minutes and works once. If you did not ask for it, ignore this email.")
                : new Mail("Recupera tu contraseña · The Archivist",
                "Recibimos una solicitud para cambiar tu contraseña:\n" + link + "\n\nEl enlace vence en " + minutes
                        + " minutos y sirve una sola vez. Si no la pediste, ignora este correo.");
    }

    static Mail passwordChanged(String locale) {
        return en(locale)
                ? new Mail("Your password changed · The Archivist",
                "Your The Archivist password was just changed and your other sessions were closed.\n\n"
                        + "If it was not you, reset your password right away from the sign-in page.")
                : new Mail("Tu contraseña cambió · The Archivist",
                "La contraseña de tu cuenta de The Archivist acaba de cambiar y se cerraron tus otras sesiones.\n\n"
                        + "Si no fuiste tú, recupérala de inmediato desde la página de inicio de sesión.");
    }
}
