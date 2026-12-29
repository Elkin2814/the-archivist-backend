-- V14: resultados de estadísticas ya calculados. La web responde con lo guardado aquí (sobrevive a reinicios y
-- despliegues) y el recálculo ocurre por detrás, de a uno, cuando el servidor está libre. Sin gamertags salvo los
-- récords, que ya salían así de la API; las filas sin uso se borran solas.
CREATE TABLE stat_snapshots (
    snapshot_key TEXT        PRIMARY KEY,
    payload      TEXT        NOT NULL,
    computed_at  TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_stat_snapshots_last_used ON stat_snapshots (last_used_at);
