package com.thearchivist.api.account.infrastructure.controllers;

import com.thearchivist.api.account.domain.ports.in.AccountViews.AccountView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.LoginResult;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import com.thearchivist.api.account.domain.ports.in.AuthUseCase;
import com.thearchivist.api.account.infrastructure.security.AuthCookies;
import com.thearchivist.api.account.infrastructure.security.AuthFilter;
import com.thearchivist.api.account.infrastructure.security.AuthWeb;
import com.thearchivist.api.account.infrastructure.security.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Registro, inicio y cierre de sesión, verificación de correo y recuperación de contraseña. Cada ruta tiene un límite
 * de intentos por IP (y por correo donde aplica) para frenar fuerza bruta y abuso del envío de correos.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    public record RegisterRequest(String email, String password, String locale) {}

    public record LoginRequest(String email, String password) {}

    public record TokenRequest(String token) {}

    public record EmailRequest(String email) {}

    public record ResetRequest(String token, String password) {}

    private final AuthUseCase auth;
    private final AuthCookies cookies;
    private final RateLimiter limiter;

    public AuthController(AuthUseCase auth, AuthCookies cookies, RateLimiter limiter) {
        this.auth = auth;
        this.cookies = cookies;
        this.limiter = limiter;
    }

    /** La cuenta con sesión iniciada; 401 si no hay. También deja la cookie anti-CSRF para las escrituras. */
    @GetMapping("/session")
    public ResponseEntity<AccountView> session(HttpServletRequest request, HttpServletResponse response) {
        cookies.ensureCsrf(request, response);
        Object resolved = request.getAttribute(AuthFilter.ATTRIBUTE);
        if (resolved instanceof Resolved r) return ResponseEntity.ok(r.account());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, String>> register(@RequestBody RegisterRequest body, HttpServletRequest request) {
        limiter.check("register:ip:" + AuthWeb.ip(request), 10, Duration.ofHours(1));
        limiter.check("register:email:" + key(body.email()), 5, Duration.ofHours(1));
        auth.register(body.email(), body.password(), body.locale());
        return ResponseEntity.accepted().body(Map.of("status", "CHECK_EMAIL"));
    }

    @PostMapping("/login")
    public AccountView login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        limiter.check("login:ip:" + AuthWeb.ip(request), 30, Duration.ofMinutes(15));
        limiter.check("login:email:" + key(body.email()), 10, Duration.ofMinutes(15));
        return start(auth.login(body.email(), body.password(), request.getHeader("User-Agent")), request, response);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        auth.logout(cookies.read(request, AuthCookies.SESSION));
        cookies.clearSession(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email")
    public AccountView verify(@RequestBody TokenRequest body, HttpServletRequest request, HttpServletResponse response) {
        limiter.check("verify:ip:" + AuthWeb.ip(request), 30, Duration.ofHours(1));
        return start(auth.verifyEmail(body.token(), request.getHeader("User-Agent")), request, response);
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resend(HttpServletRequest request) {
        Resolved current = AuthWeb.current(request);
        limiter.check("resend:" + current.account().id(), 3, Duration.ofHours(1));
        auth.resendVerification(current.account().id());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgot(@RequestBody EmailRequest body, HttpServletRequest request) {
        limiter.check("forgot:ip:" + AuthWeb.ip(request), 10, Duration.ofHours(1));
        limiter.check("forgot:email:" + key(body.email()), 5, Duration.ofHours(1));
        auth.forgotPassword(body.email());
        return ResponseEntity.accepted().body(Map.of("status", "CHECK_EMAIL"));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> reset(@RequestBody ResetRequest body, HttpServletRequest request, HttpServletResponse response) {
        limiter.check("reset:ip:" + AuthWeb.ip(request), 20, Duration.ofHours(1));
        auth.resetPassword(body.token(), body.password());
        cookies.clearSession(response);
        return ResponseEntity.noContent().build();
    }

    private AccountView start(LoginResult result, HttpServletRequest request, HttpServletResponse response) {
        // Sesión nueva: se cierra la anterior de este navegador, si había, y se renueva el token anti-CSRF.
        auth.logout(cookies.read(request, AuthCookies.SESSION));
        cookies.setSession(response, result.session().token(), result.session().expiresAt());
        cookies.ensureCsrf(request, response);
        return result.account();
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
