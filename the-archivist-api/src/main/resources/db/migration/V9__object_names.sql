-- V9: nombres legibles de poderes de líder, mejoras (techs) y objetos del juego (unidades, edificios).
--
-- Los eventos de una partida traen identificadores internos ("UnscRollingEconomy1", "unsc_inf_generic_marine",
-- "unsc_tech_recruitTraining_1"). La Metadata de la Halo API (/metadata/hw2/leader-powers, /techs y /game-objects)
-- los publica con ObjectTypeId + nombre en pantalla; aquí se guardan para mostrar "Rolling Economy" en vez del id.
-- Tablas de referencia sin datos de jugadores. object_key va en minúsculas para comparar sin mayúsculas.
--
--   LEADER_POWER  /metadata/hw2/leader-powers
--   TECH          /metadata/hw2/techs
--   GAME_OBJECT   /metadata/hw2/game-objects
--
-- object_names_sync anota cada intento de descarga: así un recurso que llega vacío o con otro formato no se pide en
-- cada arranque (se reintenta pasado un día) y uno que falló por red se reintenta en el próximo arranque.
CREATE TABLE object_names (
    kind       VARCHAR(16)  NOT NULL,
    object_key VARCHAR(150) NOT NULL,
    name       VARCHAR(200) NOT NULL,
    image_url  VARCHAR(500),
    synced_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (kind, object_key),
    CONSTRAINT ck_object_names_kind CHECK (kind IN ('LEADER_POWER', 'TECH', 'GAME_OBJECT'))
);

CREATE TABLE object_names_sync (
    kind         VARCHAR(16) PRIMARY KEY,
    attempted_at TIMESTAMPTZ NOT NULL,
    item_count   INTEGER     NOT NULL,
    CONSTRAINT ck_object_names_sync_kind CHECK (kind IN ('LEADER_POWER', 'TECH', 'GAME_OBJECT'))
);
