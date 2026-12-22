package com.thearchivist.api.account.domain.ports.out;

import com.thearchivist.api.account.domain.models.TokenPurpose;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Enlaces de un solo uso (verificar correo, recuperar contraseña), guardados como hash. */
public interface OneTimeTokenRepositoryPort {

    /** Guarda el enlace nuevo e invalida los anteriores del mismo tipo para esa cuenta. */
    void replace(UUID accountId, TokenPurpose purpose, byte[] tokenHash, Instant expiresAt);

    /** Marca el enlace como usado si sigue vigente y devuelve su cuenta; vacío si no existe, venció o ya se usó. */
    Optional<UUID> consume(byte[] tokenHash, TokenPurpose purpose, Instant now);

    /** Cuántos enlaces de ese tipo se enviaron a la cuenta desde {@code since} (para no saturar su correo). */
    int countSince(UUID accountId, TokenPurpose purpose, Instant since);
}
