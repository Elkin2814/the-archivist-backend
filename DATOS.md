# Política de datos de The Archivist

Los datos se separan en tres capas según cuánto deben vivir.

| Capa | Tablas | Vida | Para qué |
|---|---|---|---|
| 1. Referencia | `maps`, `playlists`, `seasons`, `csr_designations` (+ los 16 líderes fijos en código: `LeaderCatalog`) | Permanente. Se descarga de la Metadata de la Halo API al arrancar si falta o tiene más de 30 días | Nombres legibles |
| 2. Caché de jugadores | `players`, `player_matches`, `leaderboard_entries`, `crawl_players` | Temporal. Se borra a quien nadie consulta hace 30 días (`archivist.retention.player-cache-days`, tarea diaria 04:30) | Mostrar historial y resumen de un gamertag, clasificación oficial y cola de rastreo (aquí sí hay gamertag) |
| 3. Análisis | `matches`, `match_participants` | Permanente. **Sin gamertag**: solo partida, índice de jugador, líder, equipo, resultado, CSR y MMR exactos (antes y después) | Winrates por líder, matchups, meta, entrenamiento de modelos |

Reglas:
- Cada consulta de un jugador alimenta la capa 3 de forma idempotente (por `match_id` + `player_index`).
- Limpiar la capa 2 no toca la capa 3.
- Si Microsoft pide eliminar los datos guardados, se vacían las capas 2 y 3 (`TRUNCATE the_archivist.match_participants, the_archivist.matches, the_archivist.players CASCADE;`).
## CSR y MMR

El historial y Match Result traen, por jugador, el bloque `RatingProgress` con el valor **exacto** de antes y después de la partida (no hay que aproximarlo):

- CSR: `Tier`, `Designation`, `Raw`, `PercentToNextTier`, `MeasurementMatchesRemaining`, `Rank`.
- MMR: `Rating` (puede ser negativo) y `Variance`.
- `Designation`: 0 Unranked, 1 Bronze, 2 Silver, 3 Gold, 4 Platinum, 5 Diamond, 6 Onyx, 7 Champion (enum `Rank`). El `Tier` sube dentro de la designación y `PercentToNextTier` es la barra de avance. `Raw` y `Rank` solo tienen valor en los rangos más altos.
- El rango de una partida para las estadísticas es `csr_designation_before` (el que tenía al empezar). Las colas sin CSR dejan estas columnas en NULL.

## Ingesta de Match Result

- Cola: `matches.result_fetched_at IS NULL` y `match_type = 3` (matchmaking). Las partidas son inmutables, así que se pide Match Result **una sola vez** por partida.
- `MatchResultIngestionJob` (cada `archivist.ingestion.fixed-delay-ms`) toma hasta `max-matches-per-run` partidas, las más recientes primero, con una pausa de `delay-between-calls-ms` entre llamadas. Se detiene sola si la Halo API responde 401/403/429/5xx y reintenta en la siguiente corrida.
- Un 404 (o una partida que no se puede guardar) suma a `matches.result_attempts`; al llegar a `max-attempts` deja de reintentarse.
- `match_participants` se escribe con un upsert que **nunca pisa datos existentes** y solo rellena huecos: la fila que dejó el historial (solo el jugador consultado) se completa con Match Result (todos los jugadores) sin duplicarse.
- `Players` de Match Result es un diccionario cuya clave es el índice del jugador (el mismo `PlayerIndex` del historial). Los gamertags (`HumanPlayerId`) se descartan al deserializar y nunca se guardan en esta capa.
- **Detalle de partida** (`GET /matches/{id}/detail`): se calcula en vivo con Match Events (caché en memoria de 30 min, nada en la BD). Muestra el gamertag de cada jugador (`PlayerJoinedMatch.HumanPlayerId`) solo en la respuesta, para enlazar a su perfil y a Fair play; nunca se guarda en ninguna tabla.

## Qué partidas cuentan (`matches.result_status`)

Se calcula una sola vez al ingerir Match Result (`ResultStatus` en el dominio) y se guardan **todas** las partidas, pero solo `VALID` entra en winrates y popularidad. Las demás se conservan porque sirven para medir caídas de servidor.

| Estado | Regla | Qué es |
|---|---|---|
| `VALID` | hay ganador **y** perdedor, `MatchEndReason = 1`, `IsMatchComplete = true` | Partida normal. La única que cuenta |
| `NO_WINNER` | ningún jugador con resultado 1 (victoria) o ninguno con resultado 2 (derrota) | Caída de servidor / todos desconectados / doble derrota / empate |
| `ABNORMAL_END` | hay ganador pero `MatchEndReason <> 1` | Fin raro: se excluye hasta entender ese código |
| `INCOMPLETE` | `IsMatchComplete = false` | La Halo API la marca incompleta |
| `NULL` | `result_fetched_at IS NULL` | Todavía no se pidió Match Result |

Lo que se verificó con datos reales (1.090 partidas de matchmaking de una cuenta, 2023-2026):
- **Caída de servidor**: `MatchEndReason = 3`, `VictoryCondition = 0`, los dos equipos con `MatchOutcome = 0`, y los 6 jugadores con `PlayerMatchOutcome = 2` (derrota para ambos bandos). Fueron 35 partidas (≈3 %; probablemente algo más porque la cuenta consultada no siempre figura como "no completó"). **Duran lo normal** (mediana ~16 min; solo 2 de 35 duraron menos de 5 min), así que un filtro por duración no las detecta: hay que mirar el resultado.
- También hay partidas con fin normal (`MatchEndReason = 1`) donde ambos equipos figuran en derrota (4 casos): `NO_WINNER` las excluye igual.
- `PlayerCompletedMatch = false` **no es un error**: lo tiene quien se rinde o se va. En partidas normales, 235 jugadores con ese valor estaban en el equipo perdedor y 28 en el ganador. **No hay que filtrar por `completed_match`** (se perderían derrotas y subiría el winrate).
- `IsMatchComplete` vale `true` incluso en las caídas, por eso no alcanza solo.
- `TeamSize` siempre fue igual en ambos equipos (3v3 o 2v2), también en partidas donde alguien no llegó a cargar: el 3v2 por jugador que se cae **no** se ve ahí. Esas partidas quedan como `VALID` si hay ganador y perdedor (decisión tomada: cuentan) y se pueden aislar por duración.
- Códigos según la documentación oficial de Match Result (portal de la Halo API, operación "Halo Wars 2 - Match Result"):
  - `MatchEndReason`: 0 Unknown, 1 Completed, 2 StartedNewMission, **3 EveryoneDisconnected**, 4 InviteAccepted. Es el atributo que marca la caída de servidor. Los códigos 2 y 4 no se vieron en matchmaking.
  - `VictoryCondition` (por qué ganó el equipo ganador): 0 EndedPrematurely, 1 ObjectiveCompleted, 2 OpponentsEliminated, 255 Unknown. En las caídas es 0.
  - `MatchOutcome` (equipo) y `PlayerMatchOutcome` (jugador): 0 Unknown, 1 Win, 2 Loss, 3 Tie. La documentación avisa de que un jugador que se va antes puede tener un resultado distinto al de su equipo.
  - La API también devuelve partidas **en curso** con datos parciales (`IsMatchComplete = false`). La ingesta las deja pendientes si empezaron hace menos de `archivist.ingestion.in-progress-grace-minutes` (180) para no marcarlas `INCOMPLETE` para siempre.
  - No existe un endpoint de Metadata para estos códigos: solo están en la documentación.

### Duración

En una muestra de 98 partidas normales, el 7 % duró menos de 120 s (percentil 5 = 22 s) y casi nada entre 2 y 5 min: a partir de ~2 min son partidas reales. La duración **no es un filtro fijo**: se guarda (`matches.duration_seconds`) y cada consulta pasa su mínimo (`match_seconds >= :min`). Valor recomendado para empezar: **120 s**. Las partidas más cortas casi siempre son alguien que no carga y se rinde: el resultado no refleja la fuerza del líder.

## Vista del filtro estándar

`v_valid_participants` (V6) ya aplica: matchmaking, `result_status = 'VALID'`, `is_human` y resultado 1 o 2, donde el resultado es el **del equipo** (`COALESCE(team_outcome, outcome)`): `PlayerMatchOutcome` marca derrota a quien se va aunque su equipo gane, y eso distorsionaba el winrate del líder. V6 guarda `matches.team_size`, `match_participants.team_outcome` y re-pide una vez Match Result de las partidas de matchmaking ya guardadas para rellenarlos. La vista expone además `completed_match`, `won`, `game_mode`, `team_size`, `mmr_after` y `csr_designation_after`. Ejemplo de winrate y popularidad por líder y rango (la designación al empezar la partida):

```sql
SELECT leader_id, csr_designation_before AS rango,
       count(*) AS partidas,
       round(100.0 * count(*) FILTER (WHERE outcome = 1) / count(*), 1) AS winrate
FROM the_archivist.v_valid_participants
WHERE match_seconds >= 120
GROUP BY leader_id, csr_designation_before
HAVING count(*) >= 30;   -- muestra mínima por celda
```

Reglas: la popularidad se calcula antes del `HAVING`; mostrar siempre el tamaño de muestra y avisar que la muestra sale de las partidas de los jugadores consultados, no de toda la población.

## Caídas de servidor y poderes

`match_participant_powers` guarda los poderes de líder que lanzó cada jugador (`LeaderPowerStats`, solo los usados). Así la pregunta "¿con qué líderes/poderes se cae el servidor?" se contesta con datos propios que crecen con la ingesta:

```sql
SELECT w.power_key,
       count(DISTINCT w.match_id) FILTER (WHERE m.result_status = 'NO_WINNER' AND m.match_end_reason = 3) AS en_caidas,
       count(DISTINCT w.match_id) FILTER (WHERE m.result_status = 'VALID')                              AS en_validas
FROM the_archivist.match_participant_powers w JOIN the_archivist.matches m USING (match_id)
GROUP BY w.power_key ORDER BY en_caidas DESC;
```

Con una sola cuenta (35 caídas vs. 98 partidas normales) se vio una asociación con Cutter (74 % de las caídas vs. 50 %), Yapyap (34 % vs. 14 %), Pavium (49 % vs. 31 %) y el poder `UnscPelicanGunship` (49 % vs. 26 %). **Es sugerente, no concluyente**: ninguna pasa una corrección por comparaciones múltiples con ese tamaño de muestra. Hace falta la base grande para confirmarlo.

## Histórico, límites y recolección (medido en la Halo API)

- `Player Match History` pagina con `start` y `count`; **`count` máximo 25** (un valor mayor se recorta en silencio). La cuenta de prueba devolvió **1.114 partidas desde 2023-05-09**: la API no se limita a las últimas 25 ni a una ventana corta. Para un backfill hay que recorrer `start = 0, 25, 50…` hasta que `ResultCount = 0`.
- `Match Result` de partidas antiguas **sigue disponible** (se probó con una de mayo de 2023).
- **Límite de llamadas**: con ~4 llamadas por segundo la API respondió 429 a los pocos segundos; con una llamada cada 1,2 s (y reintento a los 5 s si aun así llegaba un 429) los recorridos completos de ~500 llamadas terminaron sin errores. Referencia de otras librerías: 10 llamadas cada 10 s. Por eso `archivist.ingestion.delay-between-calls-ms=1500`. Desde V6 el ritmo lo controla una sola puerta compartida (`HaloApiGate`, `halo.api.min-interval-ms=1200`): historial, Match Result, leaderboard, Metadata y consultas de usuarios pasan por ella, y un 429 pausa a todos según `Retry-After` (máx. 2 min). El límite del producto "Developer Access" es de 10 llamadas cada 10 s; la cuota mensual sigue sin confirmarse.
- **Leaderboard** (`/stats/hw2/player-leaderboards/csr/{seasonId}/{playlistId}`): devuelve solo el **top 250** (200 Champion + 50 Onyx), `count` máximo 250 y **ignora `start`**. No sirve para sacar "los 10 mejores de Oro o Plata". Para rangos bajos hay que descubrir jugadores desde los propios Match Result (en cada partida vienen 6 jugadores con su CSR de ese momento), lo que exige guardar gamertags en una **cola temporal aparte** (nunca en la capa 3) y revisar los términos de uso de la API antes de hacer un rastreo masivo.

## Rastreo de jugadores y clasificación (V6)

Flujo automático (`archivist.crawl.*`; se apaga con `archivist.crawl.enabled=false`):
1. **Descubrimiento** (`LeaderboardDiscoveryJob`, 90 s tras arrancar y como mucho una vez al día; si una corrida no se completa reintenta cada 30 min): baja el leaderboard de cada cola clasificatoria de la temporada más reciente y lo guarda **completo** (hasta 250 puestos, es una sola llamada por cola) en `leaderboard_entries`. Los `top-players-per-playlist` mejores de cada cola entran a la cola de rastreo `crawl_players`.
2. **Rastreo** (`PlayerCrawlJob`): toma `max-players-per-run` jugadores pendientes (cada `fixed-delay-ms`), recorre su historial de matchmaking por páginas de 25 (hasta `max-pages-per-player` / `max-history-matches`) y deja las partidas pendientes de Match Result. Se reintenta pasadas `refresh-hours`.
3. **Ingesta** de Match Result (sección anterior) completa los 6 jugadores de cada partida, sin gamertag.

Detalles medidos con la API real:
- En la Metadata real las colas clasificatorias traen `code = null` y `statsClassification` igual al modo ("Blitz", "War"), **no** "ranked": solo el nombre las distingue ("RANKED 3v3 WAR"). La detección mira clasificación, código y nombre. Hay varias entradas por nombre (distintas versiones); la API responde 404/vacío en las que no tienen leaderboard y eso no cuenta como fallo.
- Con la temporada actual hubo leaderboard en 6 colas: 1v1 Blitz, 2v2 Blitz, 2v2 X Objective, 2v2 X War, 3v3 X War y Solo X War. Algunas tienen menos de 5 jugadores con CSR ≥ 1800.

Endpoints:
- `GET /rankings/playlists`, `/rankings/players?playlistId=` (leaderboard oficial guardado, con `matchesTracked`), `/rankings/tracked?playlistId=` (clasificación propia de jugadores rastreados de todos los rangos: designación ↓, CSR ↓ —solo Onyx/Champion—, MMR ↓; activos y con `minMatches` partidas), `/rankings/crawl-status`.
- `GET /players/{gamertag}/classification`: por cola, partidas, winrate con intervalo de Wilson al 95 %, confianza (`HIGH` si el intervalo mide < 12 puntos, `MEDIUM` < 25, si no `LOW`), actividad (ACTIVE = partida en los últimos 30 días), rango actual (designación, tier, CSR, MMR, varianza), puesto en el leaderboard oficial y percentil de MMR (solo con muestra ≥ 200 y relativo a los jugadores rastreados, así que sesga hacia buenos jugadores).
- `GET /stats/leaders`, `/stats/leaders/{id}/matchups`, `/synergies` y `/breakdown` sobre `v_valid_participants`. `breakdown` devuelve en una sola llamada el win rate del líder en total y partido por tamaño de equipo, modo de juego (código de `GameMode`), mapa (el `id` de `/metadata/maps`) y rango CSR; tamaño de equipo y rango salen en su orden natural, mapas y modos de mejor a peor. Filtros: `playlistId`, `minDesignation`/`maxDesignation` (rango **antes** de la partida), `teamSize`, `gameMode`, `from`, `minSeconds` (120 por defecto), `minMatches` (30 por defecto; debajo, veredicto `INSUFFICIENT_DATA`). Un matchup cuenta una vez por rival y una sinergia por cada aliado. El intervalo de Wilson supone partidas independientes; los compañeros de equipo están correlacionados, así que es optimista.

Rendimiento: las consultas de estadísticas se midieron en ≤ 1 s con 1,8 M de participantes. Hacia ~20 M habría que cachear o precalcular agregados.

## IA (V12 y V13)

- `ai_models`: cada versión entrenada (JSON comprimido, fecha, partidas, notas del examen y si está en uso). Contiene promedios y pesos,
  nunca partidas ni jugadores. El modelo de fábrica viaja en `resources/ai/base-model.json.gz`.
- Entrena con `matches`, `match_participants`, `match_player_timeline` y `match_power_casts` (capa 3, sin gamertags). Una versión nueva
  solo reemplaza a la anterior si no sale peor en las partidas más recientes, que se apartan del entrenamiento.
- `game_items` y `match_player_items`: qué compró cada índice de jugador (unidades y edificios), cuántas veces y cuándo. Se llena con cada
  partida nueva y, si sobra cuota de la Halo API, con partidas del último año (`ITEMS_BACKFILL`).
- Las preguntas de los visitantes no se guardan ni salen en los registros.
- Los poderes se agrupan por familia y se descartan los efectos internos del juego (`PowerKeys`).
