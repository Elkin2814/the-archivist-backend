-- V7: las colas contra la máquina o cooperativas no cuentan para las estadísticas.
--
-- "VERSUS AI" y "Terminus Firefight" (clasificación FirefightStandard) las juega gente contra la IA: una victoria
-- ahí no dice nada sobre el líder frente a otros jugadores y distorsionaría el win rate. La marca se deduce del
-- nombre y la clasificación de la cola (columna generada), así que también cubre colas nuevas con esos nombres
-- que llegue a traer la Metadata, sin tocar la sincronización.
--
-- Efectos: la vista v_valid_participants deja de incluir esas partidas, y la ingesta de Match Result deja de
-- gastar llamadas en ellas (ver MatchAnalysisJdbcAdapter.findMatchesPendingResult). Las filas que ya existen no se
-- borran: quedan guardadas y simplemente no se usan.
ALTER TABLE playlists
    ADD COLUMN is_pve BOOLEAN GENERATED ALWAYS AS (
        lower(COALESCE(stats_classification, '')) LIKE 'firefight%'
        OR lower(name) LIKE '%versus ai%'
    ) STORED;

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
  AND NOT EXISTS (SELECT 1 FROM playlists pl WHERE pl.playlist_id = m.playlist_id AND pl.is_pve);
