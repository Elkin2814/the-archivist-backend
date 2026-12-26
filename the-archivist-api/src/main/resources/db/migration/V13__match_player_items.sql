-- V13: qué unidades y edificios produjo cada jugador, para que la IA aprenda también de composiciones de ejército y
-- de expansiones. Sin gamertag, como el resto de la capa permanente.
--
-- Una fila por jugador-en-partida. items es una lista plana de grupos de 4 números:
--     id del objeto (game_items), cantidad, segundo del primero, segundo del segundo (-1 si solo hubo uno)
-- Así cada jugador ocupa ~150 bytes; una fila por unidad ocuparía unas 8 veces más con cientos de miles de partidas.
-- Las unidades gratis (invocadas por un poder, clones, las que da el mapa) no se guardan: no son decisiones de compra.
CREATE TABLE game_items (
    item_id  SMALLSERIAL PRIMARY KEY,
    item_key VARCHAR(96) NOT NULL UNIQUE
);

CREATE TABLE match_player_items (
    match_id     UUID       NOT NULL REFERENCES matches (match_id) ON DELETE CASCADE,
    player_index SMALLINT   NOT NULL,
    items        SMALLINT[] NOT NULL,
    PRIMARY KEY (match_id, player_index)
);

-- Las partidas que ya tenían sus eventos resumidos no guardaron esto: se vuelven a pedir poco a poco, cuando no hay
-- partidas nuevas pendientes (archivist.events.items-backfill-days).
ALTER TABLE match_event_fetch ADD COLUMN items_saved BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX ix_match_event_fetch_items_missing ON match_event_fetch (match_id) WHERE status = 'OK' AND NOT items_saved;
