package com.thearchivist.api.account.infrastructure.controllers;

import com.thearchivist.api.account.domain.ports.in.AccountUseCase;
import com.thearchivist.api.account.domain.ports.in.AccountViews.AccountView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.Resolved;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SearchView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SessionView;
import com.thearchivist.api.account.infrastructure.security.AuthCookies;
import com.thearchivist.api.account.infrastructure.security.AuthWeb;
import com.thearchivist.api.account.infrastructure.security.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

/** Perfil y ajustes de la cuenta con sesión iniciada. */
@RestController
@RequestMapping("/account")
public class AccountController {

    public record ProfileRequest(String displayName, String gamertag) {}

    public record PasswordRequest(String currentPassword, String newPassword) {}

    public record DeleteRequest(String password) {}

    public record SearchRequest(String gamertag) {}

    private final AccountUseCase accounts;
    private final AuthCookies cookies;
    private final RateLimiter limiter;

    public AccountController(AccountUseCase accounts, AuthCookies cookies, RateLimiter limiter) {
        this.accounts = accounts;
        this.cookies = cookies;
        this.limiter = limiter;
    }

    @GetMapping
    public AccountView profile(HttpServletRequest request) {
        return accounts.profile(AuthWeb.current(request).account().id());
    }

    @PatchMapping
    public AccountView update(@RequestBody ProfileRequest body, HttpServletRequest request) {
        return accounts.update(AuthWeb.current(request).account().id(), body.displayName(), body.gamertag());
    }

    @PostMapping("/password")
    public ResponseEntity<Void> password(@RequestBody PasswordRequest body, HttpServletRequest request) {
        Resolved current = AuthWeb.current(request);
        limiter.check("password:" + current.account().id(), 10, Duration.ofHours(1));
        accounts.changePassword(current.account().id(), current.sessionId(), body.currentPassword(), body.newPassword());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@RequestBody DeleteRequest body, HttpServletRequest request, HttpServletResponse response) {
        Resolved current = AuthWeb.current(request);
        limiter.check("delete:" + current.account().id(), 10, Duration.ofHours(1));
        accounts.delete(current.account().id(), body.password());
        cookies.clearSession(response);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sessions")
    public List<SessionView> sessions(HttpServletRequest request) {
        Resolved current = AuthWeb.current(request);
        return accounts.sessions(current.account().id(), current.sessionId());
    }

    @DeleteMapping("/sessions")
    public ResponseEntity<Void> revokeOthers(HttpServletRequest request) {
        Resolved current = AuthWeb.current(request);
        accounts.revokeOtherSessions(current.account().id(), current.sessionId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/searches")
    public List<SearchView> searches(HttpServletRequest request) {
        return accounts.searches(AuthWeb.current(request).account().id());
    }

    @PostMapping("/searches")
    public ResponseEntity<Void> saveSearch(@RequestBody SearchRequest body, HttpServletRequest request) {
        accounts.saveSearch(AuthWeb.current(request).account().id(), body.gamertag());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/searches")
    public ResponseEntity<Void> clearSearches(HttpServletRequest request) {
        accounts.clearSearches(AuthWeb.current(request).account().id());
        return ResponseEntity.noContent().build();
    }
}
