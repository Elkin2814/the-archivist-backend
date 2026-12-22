-- V10: cuentas de usuario (solo para quitar anuncios y guardar el perfil propio) y pagos.
--
-- Seguridad:
--   * La contraseña se guarda como hash PBKDF2-HMAC-SHA256 con sal propia (nunca en claro).
--   * Las sesiones y los enlaces de un solo uso (verificar correo, recuperar contraseña) guardan solo el SHA-256 del
--     token: quien lea la base no puede usarlos.
--   * Borrar una cuenta borra en cascada sus sesiones, enlaces, búsquedas y suscripción. Los pagos quedan para la
--     contabilidad, sin la cuenta (account_id pasa a NULL) y sin datos personales.
--
-- Estas tablas no tocan la capa permanente de partidas: el gamertag de una cuenta es el que la persona elige mostrar
-- como "su perfil" y desaparece con la cuenta.

CREATE TABLE accounts (
    id                  UUID PRIMARY KEY,
    email               VARCHAR(254) NOT NULL,
    email_normalized    VARCHAR(254) NOT NULL UNIQUE,
    password_hash       VARCHAR(255) NOT NULL,
    email_verified_at   TIMESTAMPTZ,
    display_name        VARCHAR(40),
    gamertag            VARCHAR(16),
    locale              VARCHAR(5)   NOT NULL DEFAULT 'es',
    failed_logins       INTEGER      NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_login_at       TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE account_sessions (
    id           UUID PRIMARY KEY,
    account_id   UUID        NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    family_id    UUID        NOT NULL,
    token_hash   BYTEA       NOT NULL UNIQUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ NOT NULL,
    revoked_at   TIMESTAMPTZ,
    replaced_by  UUID,
    user_agent   VARCHAR(200)
);
CREATE INDEX ix_account_sessions_account ON account_sessions (account_id);
CREATE INDEX ix_account_sessions_family ON account_sessions (family_id);

CREATE TABLE account_tokens (
    token_hash BYTEA PRIMARY KEY,
    account_id UUID        NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    purpose    VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    CONSTRAINT ck_account_tokens_purpose CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD'))
);
CREATE INDEX ix_account_tokens_account ON account_tokens (account_id, purpose);

CREATE TABLE account_searches (
    account_id   UUID        NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    gamertag_key VARCHAR(16) NOT NULL,
    gamertag     VARCHAR(16) NOT NULL,
    searched_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, gamertag_key)
);

-- Un registro por cuenta: hasta cuándo no ve anuncios y si el plan se renueva solo.
CREATE TABLE subscriptions (
    account_id         UUID PRIMARY KEY REFERENCES accounts (id) ON DELETE CASCADE,
    plan               VARCHAR(20) NOT NULL,
    auto_renew         BOOLEAN     NOT NULL DEFAULT FALSE,
    current_period_end TIMESTAMPTZ NOT NULL,
    provider           VARCHAR(30) NOT NULL,
    provider_ref       VARCHAR(120),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payments (
    id           UUID PRIMARY KEY,
    account_id   UUID        REFERENCES accounts (id) ON DELETE SET NULL,
    reference    VARCHAR(64) NOT NULL UNIQUE,
    plan         VARCHAR(20) NOT NULL,
    auto_renew   BOOLEAN     NOT NULL,
    amount_cents INTEGER     NOT NULL,
    currency     CHAR(3)     NOT NULL,
    provider     VARCHAR(30) NOT NULL,
    provider_ref VARCHAR(120),
    status       VARCHAR(16) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    paid_at      TIMESTAMPTZ,
    CONSTRAINT ck_payments_status CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED'))
);
CREATE INDEX ix_payments_account ON payments (account_id, created_at DESC);
