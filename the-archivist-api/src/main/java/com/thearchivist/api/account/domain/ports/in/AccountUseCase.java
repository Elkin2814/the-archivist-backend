package com.thearchivist.api.account.domain.ports.in;

import com.thearchivist.api.account.domain.ports.in.AccountViews.AccountView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SearchView;
import com.thearchivist.api.account.domain.ports.in.AccountViews.SessionView;

import java.util.List;
import java.util.UUID;

/** Perfil, contraseña, sesiones y búsquedas de la cuenta con sesión iniciada. */
public interface AccountUseCase {

    AccountView profile(UUID accountId);

    AccountView update(UUID accountId, String displayName, String gamertag);

    void changePassword(UUID accountId, UUID currentSessionId, String currentPassword, String newPassword);

    void delete(UUID accountId, String password);

    List<SessionView> sessions(UUID accountId, UUID currentSessionId);

    void revokeOtherSessions(UUID accountId, UUID currentSessionId);

    List<SearchView> searches(UUID accountId);

    void saveSearch(UUID accountId, String gamertag);

    void clearSearches(UUID accountId);
}
