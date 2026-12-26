-- V12: modelos de la IA (guías, consejero y análisis de partida).
--
-- Cada fila es un modelo entrenado con las partidas archivadas. payload es el JSON completo comprimido (gzip); no
-- contiene partidas ni jugadores, solo pesos y promedios. evaluation es su examen con partidas que no vio al aprender.
--   ACTIVE    el que está en uso (uno solo)
--   ARCHIVED  usados antes
--   REJECTED  no superó al que estaba en uso: queda la nota, sin contenido
CREATE TABLE ai_models (
    id             BIGSERIAL PRIMARY KEY,
    schema_version INTEGER      NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    trained_at     TIMESTAMPTZ  NOT NULL,
    matches        INTEGER      NOT NULL,
    evaluation     JSONB,
    note           VARCHAR(300),
    payload        BYTEA,
    CONSTRAINT ck_ai_models_status CHECK (status IN ('ACTIVE', 'ARCHIVED', 'REJECTED'))
);

CREATE UNIQUE INDEX ux_ai_models_active ON ai_models (status) WHERE status = 'ACTIVE';
