-- V8: eventos de partida (Halo Wars 2 - Match Events) y "Juego limpio".
--
-- De cada partida se pide una sola vez GET /stats/hw2/matches/{matchId}/events y NO se guarda el JSON completo:
-- se resume en tablas pequeñas y anónimas (sin gamertag), igual que match_participants.
--   * match_event_fetch: resultado de la petición (OK, PARTIAL = la API aún no tiene todos los eventos,
--     UNAVAILABLE = la API ya no los tiene, ERROR).
--   * match_player_timeline: foto por minuto de cada jugador (recursos guardados, recursos ganados en total,
--     población, nivel tecnológico, experiencia de mando, unidades entrenadas y poderes lanzados hasta ese minuto).
--     Es la base de la "curva normal" por líder.
--   * match_power_casts: cada lanzamiento de poder de líder (ráfagas de < 2 s colapsadas en uno).
--   * match_integrity_flags: señales de posible trampa detectadas en la partida (reglas de lo imposible).
-- Una partida con una señal de severidad 3 deja de contar para las estadísticas (vista v_valid_participants):
-- son datos sucios. Las filas no se borran: si una regla resulta injusta se baja su severidad y vuelven a contar.

CREATE TABLE match_event_fetch (
    match_id      UUID PRIMARY KEY REFERENCES matches (match_id) ON DELETE CASCADE,
    status        VARCHAR(16) NOT NULL,
    is_complete   BOOLEAN,
    event_count   INTEGER,
    payload_bytes INTEGER,
    attempts      INTEGER     NOT NULL DEFAULT 1,
    last_error    VARCHAR(300),
    fetched_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_match_event_fetch_status ON match_event_fetch (status);

CREATE TABLE match_player_timeline (
    match_id       UUID     NOT NULL REFERENCES matches (match_id) ON DELETE CASCADE,
    player_index   INTEGER  NOT NULL,
    minute         SMALLINT NOT NULL,
    supply         INTEGER,
    energy         INTEGER,
    total_supply   INTEGER,
    total_energy   INTEGER,
    population     INTEGER,
    population_cap INTEGER,
    tech_level     INTEGER,
    command_points INTEGER,
    command_xp     INTEGER,
    units_trained  INTEGER  NOT NULL DEFAULT 0,
    powers_cast    INTEGER  NOT NULL DEFAULT 0,
    PRIMARY KEY (match_id, player_index, minute)
);

CREATE TABLE match_power_casts (
    match_id     UUID        NOT NULL REFERENCES matches (match_id) ON DELETE CASCADE,
    player_index INTEGER     NOT NULL,
    power_key    VARCHAR(96) NOT NULL,
    t_ms         INTEGER     NOT NULL,
    PRIMARY KEY (match_id, player_index, power_key, t_ms)
);

CREATE TABLE match_integrity_flags (
    match_id     UUID        NOT NULL REFERENCES matches (match_id) ON DELETE CASCADE,
    player_index INTEGER     NOT NULL,
    detector     VARCHAR(40) NOT NULL,
    severity     SMALLINT    NOT NULL,
    t_ms         INTEGER     NOT NULL,
    observed     DOUBLE PRECISION,
    threshold    DOUBLE PRECISION,
    detail       VARCHAR(300),
    PRIMARY KEY (match_id, player_index, detector, t_ms)
);

CREATE INDEX ix_match_integrity_flags_severity ON match_integrity_flags (severity, match_id);

-- Misma vista que V7 + excluir partidas con una señal grave.
CREATE OR REPLACE VIEW v_valid_participants AS
SELECT p.match_id,
       p.player_index,
       p.team_id,
       p.leader_id,
       p.outcome,
       p.csr_designation_before,
       p.csr_tier_before,
       p.csr_raw_before,
       p.mmr_before,
       p.duration_seconds AS player_seconds,
       m.playlist_id,
       m.season_id,
       m.map_id,
       m.start_date,
       m.duration_seconds AS match_seconds,
       p.team_outcome,
       p.completed_match,
       (COALESCE(p.team_outcome, p.outcome) = 1) AS won,
       m.game_mode,
       p.team_size,
       p.mmr_after,
       p.csr_designation_after
FROM match_participants p
         JOIN matches m ON m.match_id = p.match_id
WHERE m.result_status = 'VALID'
  AND m.match_type = 3
  AND p.is_human
  AND COALESCE(p.team_outcome, p.outcome) IN (1, 2)
  AND NOT EXISTS (SELECT 1 FROM playlists pl WHERE pl.playlist_id = m.playlist_id AND pl.is_pve)
  AND NOT EXISTS (SELECT 1 FROM match_integrity_flags f WHERE f.match_id = m.match_id AND f.severity >= 3);
