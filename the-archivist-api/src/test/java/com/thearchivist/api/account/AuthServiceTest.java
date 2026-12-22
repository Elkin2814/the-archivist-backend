package com.thearchivist.api.account;

import com.thearchivist.api.account.application.services.AccountSettings;
import com.thearchivist.api.account.application.services.AccountViewFactory;
import com.thearchivist.api.account.application.services.AuthService;
import com.thearchivist.api.account.domain.models.AccountException;
import com.thearchivist.api.account.domain.models.Plan;
import com.thearchivist.api.account.domain.ports.in.AccountViews.LoginResult;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import com.thearchivist.api.account.infrastructure.security.Pbkdf2PasswordHasher;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthServiceTest {

    private static final String EMAIL = "elkin@gmail.com";
    private static final String PASS = "spartan-117-halo-wars";

    private final AccountFakes.MutableClock clock = new AccountFakes.MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
    private final AccountFakes.Store store = new AccountFakes.Store(clock);
    private final AccountFakes.Mailbox mail = new AccountFakes.Mailbox();
    private final AccountSettings settings = AccountSettings.defaults("https://archivist.gg",
            List.of(new Plan("MONTHLY", 170, "USD", 30)));
    private final AuthService auth = new AuthService(store, store, store, new Pbkdf2PasswordHasher(1000), mail,
            new AccountViewFactory(new AccountFakes.Billing(), clock), settings, clock);

    private LoginResult registerAndVerify() {
        auth.register(EMAIL, PASS, "es");
        return auth.verifyEmail(mail.lastToken("/account/verify"), "Chrome");
    }

    @Test
    void registroPideVerificarAntesDeEntrar() {
        auth.register(" Elkin@Gmail.com ", PASS, "es");
        assertEquals(1, mail.sent.size());
        assertTrue(mail.sent.get(0).body().startsWith("¡Bienvenido"));
        AccountException e = assertThrows(AccountException.class, () -> auth.login(EMAIL, PASS, "Chrome"));
        assertEquals(AccountException.Code.EMAIL_NOT_VERIFIED, e.code());

        LoginResult result = auth.verifyEmail(mail.lastToken("/account/verify"), "Chrome");
        assertTrue(result.account().emailVerified());
        assertNotNull(result.session().token());
        assertTrue(auth.resolve(result.session().token(), "Chrome").isPresent());
    }

    @Test
    void elEnlaceDeVerificacionSirveUnaSolaVez() {
        auth.register(EMAIL, PASS, "es");
        String token = mail.lastToken("/account/verify");
        auth.verifyEmail(token, "Chrome");
        AccountException e = assertThrows(AccountException.class, () -> auth.verifyEmail(token, "Chrome"));
        assertEquals(AccountException.Code.INVALID_TOKEN, e.code());
    }

    @Test
    void registrarUnCorreoExistenteNoLoDelataYAvisaAlDueno() {
        registerAndVerify();
        int before = store.accounts.size();
        auth.register(EMAIL, "otra-clave-cualquiera-9", "es");   // misma respuesta: no lanza nada
        assertEquals(before, store.accounts.size());
        assertTrue(mail.sent.get(mail.sent.size() - 1).subject().startsWith("Intentaron registrarse"));
    }

    @Test
    void contrasenasDebilesSeRechazan() {
        assertEquals(AccountException.Code.WEAK_PASSWORD,
                assertThrows(AccountException.class, () -> auth.register(EMAIL, "corta", "es")).code());
        assertEquals(AccountException.Code.WEAK_PASSWORD,
                assertThrows(AccountException.class, () -> auth.register(EMAIL, "1234567890", "es")).code());
        assertEquals(AccountException.Code.WEAK_PASSWORD,
                assertThrows(AccountException.class, () -> auth.register(EMAIL, "elkin-super-clave", "es")).code());
        assertEquals(AccountException.Code.INVALID_INPUT,
                assertThrows(AccountException.class, () -> auth.register("no-es-correo", PASS, "es")).code());
    }

    @Test
    void cincoFallosBloqueanLaCuentaUnRato() {
        registerAndVerify();
        for (int i = 0; i < 5; i++) {
            assertEquals(AccountException.Code.INVALID_CREDENTIALS,
                    assertThrows(AccountException.class, () -> auth.login(EMAIL, "mala-clave-12345", "x")).code());
        }
        assertEquals(AccountException.Code.LOCKED,
                assertThrows(AccountException.class, () -> auth.login(EMAIL, PASS, "x")).code());
        clock.advance(Duration.ofMinutes(16));
        assertNotNull(auth.login(EMAIL, PASS, "x").session());
    }

    @Test
    void correoDesconocidoDaElMismoError() {
        assertEquals(AccountException.Code.INVALID_CREDENTIALS,
                assertThrows(AccountException.class, () -> auth.login("nadie@gmail.com", PASS, "x")).code());
    }

    @Test
    void laSesionRotaYDetectaReusoDeUnTokenViejo() {
        String first = registerAndVerify().session().token();
        clock.advance(Duration.ofHours(25));
        Resolved rotated = auth.resolve(first, "Chrome").orElseThrow();
        assertNotNull(rotated.rotated());
        String second = rotated.rotated().token();

        // Dentro del margen de gracia el token viejo aún vale (peticiones simultáneas), sin rotar otra vez.
        Optional<Resolved> grace = auth.resolve(first, "Chrome");
        assertTrue(grace.isPresent());
        assertNull(grace.get().rotated());

        // Pasado el margen, usar el viejo es señal de robo: se cierra toda la familia, también el nuevo.
        clock.advance(Duration.ofMinutes(5));
        assertFalse(auth.resolve(first, "Chrome").isPresent());
        assertFalse(auth.resolve(second, "Chrome").isPresent());
    }

    @Test
    void laSesionVence() {
        String token = registerAndVerify().session().token();
        clock.advance(Duration.ofHours(20));
        assertTrue(auth.resolve(token, "x").isPresent());
        auth.logout(token);
        assertFalse(auth.resolve(token, "x").isPresent());
    }

    @Test
    void recuperarContrasenaCierraTodasLasSesiones() {
        String token = registerAndVerify().session().token();
        auth.forgotPassword("ELKIN@gmail.com");
        String reset = mail.lastToken("/account/reset");
        assertNotNull(reset);
        assertEquals(AccountException.Code.WEAK_PASSWORD,
                assertThrows(AccountException.class, () -> auth.resetPassword(reset, "corta")).code());
        auth.resetPassword(reset, "nueva-clave-cutter-2026");   // el enlace sigue vivo tras el intento débil
        assertFalse(auth.resolve(token, "x").isPresent());
        assertNotNull(auth.login(EMAIL, "nueva-clave-cutter-2026", "x").session());
        assertThrows(AccountException.class, () -> auth.resetPassword(reset, "otra-clave-larga-77"));
    }

    @Test
    void recuperarConCorreoDesconocidoNoEnviaNada() {
        auth.forgotPassword("nadie@gmail.com");
        auth.forgotPassword("no-es-un-correo");
        assertEquals(0, mail.sent.size());
    }

    @Test
    void noSeSaturaElCorreoDeNadie() {
        registerAndVerify();
        int before = mail.sent.size();
        for (int i = 0; i < 10; i++) auth.forgotPassword(EMAIL);
        assertEquals(before + settings.maxMailsPerHour(), mail.sent.size());
    }
}
