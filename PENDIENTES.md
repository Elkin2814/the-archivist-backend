# Pendientes de The Archivist

Última actualización: 6-dic-2026. Lo marcado con ✅ ya está hecho y verificado; lo demás espera.

## 1. Ingesta nocturna (se lanza cuando des la orden)

Objetivo: dejar el rastreo corriendo toda la noche para llenar la capa 3 (`matches`, `match_participants`) con el máximo de partidas válidas.

Antes de empezar
- [ ] Revisar en el portal de la Halo API (Developer Access) la **cuota mensual** de tu suscripción. Es el único dato que falta para saber cuánto se puede gastar en una noche.
- [ ] Decidir si se pausa el rastreo que ya está corriendo (`archivist.crawl.enabled=false`) hasta la orden.

Parámetros sugeridos para la noche (en `.env` o como argumentos; ajustar según la cuota)
- `archivist.crawl.top-players-per-playlist=250` → rastrea todo el leaderboard (hoy son 15 por cola).
- `archivist.crawl.max-players-per-run=10` y `archivist.crawl.fixed-delay-ms=60000` → más jugadores por ciclo.
- `archivist.ingestion.fixed-delay-ms=30000` → ingiere Match Results más seguido.
- El freno real es `HaloApiGate`: un mínimo de 1200 ms entre llamadas (≈ 50 por minuto como máximo) y espera automática ante un 429. Es decir, ≈ 3.000 llamadas por hora si no se cambia.

Durante / al amanecer (consultas en la base)
```sql
-- cola de rastreo por estado
SELECT status, count(*) FROM the_archivist.crawl_players GROUP BY status;
-- partidas archivadas y partidas válidas
SELECT count(*) FROM the_archivist.matches;
SELECT count(DISTINCT match_id) FROM the_archivist.v_valid_participants;
-- estado de ingesta de resultados
SELECT result_status, count(*) FROM the_archivist.matches GROUP BY result_status;
```
- Buscar en el log `429` / `HaloApiUnavailable`: si salen muchos, subir `halo.api.min-interval-ms`.
- Los gamertags viven solo en la capa 2 y se purgan a los 30 días; la capa 3 nunca los guarda.

## 2. Caché nocturna de estadísticas (por construir)

El meta es estático desde la temporada 15, así que basta recalcular una vez al día.
- [ ] Job a las 4:00 a. m. que precalcule `/stats/leaders` (Todos, 1v1, 2v2, 3v3) y `breakdown` + `matchups` de los 16 líderes, y los guarde (tabla o memoria).
- [ ] Servir desde ahí y añadir `Cache-Control` a las respuestas.
- Hoy las consultas tardan ≈ 1 s con 1,8 M de participantes; la caché hace falta de ~20 M en adelante.

## 3. Datos editoriales

- [ ] **Dificultad de cada líder** (LOW / MEDIUM / HIGH): la Halo API no la entrega. Rellenar los 16 valores en `leader/domain/models/LeaderDifficulty.java` (hay un ejemplo en el comentario). Mientras tanto la web muestra "Por definir".

## 4. Frontend

✅ Hecho (datos reales, 22-nov-2026): Inicio (cifras, más jugados, mejor win rate, mejores dúos, mapas, mejores jugadores, actividad), Rankings (oficial con líder principal y win rate, clasificación propia, distribución por división, récords), Estadísticas (líderes por banda de rango y tendencia de 30 días, mapas con UNSC vs Desterrados, poderes, modos/colas/duración), Sinergia (matriz 16×16, dúos, tríos, mejor dúo por mapa), Guías basadas en datos, Líder › Poderes y Estrategia, rango por cola en el perfil, zoom tipo editor en la línea de eventos.

Pendiente
- [ ] Unidades: hoy no se guarda qué unidades se entrenan (solo cuántas). Habría que agregarlo a la capa permanente desde los eventos.
- [ ] Tendencia por temporada (hoy es "últimos 30 días frente al total").
- [ ] Imágenes de mapas: se muestran si la Metadata trae `image_url`.

## 5. Calidad

- [ ] Correr `mvn test` en IntelliJ (esperado: 127 pruebas, 0 fallos).
- [ ] Hacer commit cuando lo revises (no se ha hecho ninguno).

## 6. Límites conocidos de los datos

- La muestra sale de los jugadores rastreados (top de leaderboards + sus partidas): sesgada hacia jugadores de élite; la API no permite listar rangos bajos.
- El leaderboard de la temporada 15 incluye jugadores inactivos desde 2022; por eso existe la lógica de jugadores «dormidos» (historial corto y revisita mensual).
- El intervalo de Wilson supone partidas independientes; los compañeros comparten resultado, así que es algo optimista.

## 7. Juego limpio (16-nov-2026)

✅ Hecho: V8 (match_event_fetch, match_player_timeline, match_power_casts, match_integrity_flags y vista que excluye partidas con señal grave), job de eventos, detectores (recursos de inicio imposibles, experiencia de mando imposible, poder caro antes de 30 s, relanzamiento más rápido que el 99 %, economía fuera de la curva del líder), endpoints `/integrity/overview` y `/integrity/players/{gamertag}`, pantalla «Juego limpio» con curva p10–p90.

Pendiente
- [ ] Verificar el formato real de los eventos con las muestras de `event-samples/` (los nombres de campos se tomaron de wrappers y pueden diferir) y ajustar `MatchEventsAnalyzer`. Luego quitar `archivist.events.dump-dir`.
- [ ] Revisar los umbrales con datos reales antes de anunciar la sección (falsos positivos).
- [ ] Detector «ultimate antes de 5:00» y de boosting (necesitan el nivel de cada poder y datos de abandonos).
- [ ] Build order de 0–5 min por líder y timings (T2, primer poder) con los mismos eventos.

## 8. Cuentas, anuncios y pagos (22-nov-2026)

✅ Hecho: V10 (cuentas, sesiones, enlaces de un solo uso, búsquedas, suscripciones, pagos), registro con verificación por correo, login, recuperación y cambio de contraseña, sesiones rotativas en cookie httpOnly, anti-CSRF, bloqueo y límites de intentos, borrar cuenta, perfil con gamertag, historial de búsquedas, planes sin anuncios con pago de prueba (sandbox), espacios de anuncios (AdSense) que se ocultan con plan activo. Detalle de configuración en `DESPLIEGUE.md`.

Pendiente
- [ ] Elegir pasarela real (Mercado Pago, Wompi, Paddle...) y escribir su adaptador de `PaymentGatewayPort` (crear el enlace de pago y validar la firma del webhook).
- [ ] Cuenta de AdSense aprobada y bloques de anuncio (`VITE_ADSENSE_CLIENT`, `VITE_ADSENSE_SLOTS`), `ads.txt` en la raíz del sitio y aviso de cookies/consentimiento para visitantes de Europa.
- [ ] Páginas de privacidad y términos (las piden AdSense y cualquier pasarela).
- [ ] Contraseña de aplicación de Google para el correo (ver `DESPLIEGUE.md`).

## 9. Revisión móvil y siguientes ideas (5-dic-2026)

✅ Hecho (entrega 16): vista móvil de Historial y Juego limpio sin solapamientos, tarjetas de carga (skeletons) en líderes y estadísticas, se quitó «Dificultad» del rendimiento general, aviso de «problemas con Halo Waypoint», selectores de Guías con el menú propio y el cambio de idioma más compacto en escritorio. Imágenes de poderes: el lector ahora las busca en todo el bloque de la Metadata y la migración V11 fuerza la descarga de nuevo.

Pendiente
- [ ] Imágenes de poderes: reiniciar el back y revisar el log (`Halo Metadata /…: N de M con imagen`). Si ningún ítem trae imagen, el log imprime el primer ítem para ver dónde está el campo. Faltan nombres de `UnscLotusMines1_MP` y `RMOdstDrop`.
- [ ] Estrategia por líder: elegir mapa y ubicación de la base principal y detectar patrones de victoria (por eventos: aperturas, primer poder, tecnologías; agrupar partidas parecidas, quizá con un LLM para describirlas). Por ahora basta un resumen sencillo.
- [ ] Guías «arma tu partida» (elegir aliados y rivales): se queda como está.
- [ ] Afinar los rangos de CSR (cortes por rango) más adelante.
- [ ] Dificultad por líder: definir cómo medirla antes de volver a mostrarla.

## 10. Revisión completa (6-dic-2026)

Recorrido de todas las pantallas contra la base real y lectura del código. Guías sigue en beta: no cuenta su revisión humana.

### 10.1 Urgente: la Halo API dejó de responder
Síntomas: el detalle de partida y buscar un jugador nuevo devuelven 503 en ~100 ms; la última partida archivada es del 3-dic y los
eventos están quietos (78.445 listos, 427 pendientes). Lo ya guardado se sigue sirviendo bien.
- [ ] En la ventana del backend buscar `Halo API respondió HTTP …` (la versión nueva imprime el cuerpo y el `Retry-After`):
  - `429` con `Retry-After` muy largo o "quota": se agotó la **cuota mensual** (ver §1, primer punto) → revisar el portal y bajar
    el ritmo del rastreo (`archivist.crawl.*`, `archivist.events.*`, `halo.api.min-interval-ms`).
  - `401` / `403`: la llave fue rechazada o suspendida → regenerarla y actualizar `HALO_API_KEY`.
  - `no_key`: el backend arrancó sin `HALO_API_KEY` (la variable de Windows no llegó a esa ventana).
  - `network`: internet o DNS del equipo.
- En desarrollo, el aviso rojo de la web ahora muestra la causa debajo del mensaje general (la respuesta trae `reason`).
- [ ] El backend solo pausa 2 min tras un 429 aunque la API pida horas: respetar un `Retry-After` largo.
- [ ] Mostrar "datos de hace N días" cuando la API no responde y se sirve lo guardado (hoy solo se ve "Actualizado hace 3 días").

### 10.2 Datos y rendimiento
- [ ] El detalle de partida pide los eventos a la API en vivo y no los guarda: cuando la API los retire, esa partida deja de abrirse.
      Guardar una línea de tiempo compacta (sin gamertags) la haría permanente.
- [ ] Resumen y clasificación de un jugador se calculan en cada visita (~1 s cada uno; la pestaña tarda ~3 s): caché corta.
- [ ] Nombres de poderes sin limpiar en Estadísticas › Poderes (ej. "RMOdst Drop", mezcla de mayúsculas): normalizar desde la Metadata.
- [ ] La página 404 muestra el título "Inicio" y un espacio publicitario.

### 10.3 Publicación y SEO
- [ ] `public/` solo tiene logo e íconos: faltan `robots.txt` y un sitemap (`ads.txt` ya está en §8).
- [ ] Un solo `<title>` y una sola descripción para toda la web: títulos y metadatos por página; valorar prerender (es una SPA).

### 10.4 Cuentas (lo que ya existe está en `DESPLIEGUE.md`)
- [ ] Cambiar de correo (verificando el nuevo y avisando al anterior).
- [ ] Aviso por correo al iniciar sesión desde un dispositivo nuevo (el de cambio de contraseña ya existe).
- [ ] Verificación en dos pasos (TOTP) opcional.
- [ ] Revisar contraseñas filtradas (lista de comunes o Have I Been Pwned por prefijo).
- [ ] Aceptar términos en el registro (casilla y fecha guardada).
- [ ] Exportar los datos de la cuenta (borrarla ya existe).

### 10.5 Operación y calidad
- [ ] Copias de seguridad de la base (`pg_dump` programado): la base permanente es el activo principal y hoy no tiene respaldo.
- [ ] Cambiar la contraseña de Postgres (`admin`) y confirmar la ruta de `psql.exe` en `3-base-de-datos.bat`.
- [ ] Decidir el registro a archivo del backend (`_control\backend.log`) y el supervisor `0-supervisor-backend.bat`.
- [ ] Contenedor (Dockerfile) e integración continua (compilar y probar en cada cambio).
- [ ] Pruebas automáticas del front (hoy no hay); el backend tiene 127 (en §5 dice 48).
- [ ] Limpieza: `api.seasons` y `api.subscription` del cliente y el texto `common.comingSoon` no se usan.

✅ Hecho en esta revisión: menú lateral sin animación de ancho ni efecto de vidrio; Rankings servidos desde la base con caché de 3 min
y precalentamiento al arrancar; selector de líder de Guías con estado de carga/error; causa visible de los errores de Halo;
historial con año en partidas de años anteriores; números de Juego limpio con el mismo formato que el resto.

## 11. Requisitos de AdSense (7-dic-2026)

Hecho en la entrega 18 (el texto legal es una base: que un abogado lo revise antes de publicar):
- [x] Políticas de privacidad, términos y cookies en `/legal/privacy`, `/legal/terms`, `/legal/cookies` (es/en), enlazadas en el pie del menú.
- [x] Aviso de cookies: AdSense solo se carga si la persona pulsa "Aceptar anuncios"; "Preferencias de cookies" lo reabre.
- [x] `robots.txt`, `sitemap.xml` y `ads.txt` se generan al compilar con `VITE_SITE_URL` y `VITE_ADSENSE_CLIENT` (sin esas variables no se generan).
- [x] Título y descripción por sección; la 404 ya no dice "Inicio" ni muestra anuncio; sin anuncios en las páginas legales.

Falta antes de pedir la aprobación:
- [ ] Definir `VITE_OPERATOR_NAME` y `VITE_CONTACT_EMAIL` (hoy las políticas muestran marcadores) y un correo real con el dominio.
- [ ] Dominio con HTTPS y desplegar; compilar con `VITE_SITE_URL`; enviar el sitemap en Search Console.
- [ ] Alta en AdSense: `VITE_ADSENSE_CLIENT` y los bloques en `VITE_ADSENSE_SLOTS`.
- [ ] Para visitantes de la UE/Reino Unido/Suiza Google exige un aviso certificado (CMP): al aprobarse, activar "Privacidad y mensajes" de AdSense; el aviso propio sirve mientras tanto.
- [ ] Contenido suficiente para que no lo rechacen por "poco contenido" (Guías, textos propios en inicio y líderes).
- [ ] Casilla de aceptar términos en el registro (con fecha guardada).
- [ ] Revisar con un abogado la política de datos (Ley 1581): inscripción de bases de datos en el RNBD si aplica.
- La condición de Halo (todas las funciones abiertas; el plan solo quita anuncios) ya está escrita en los términos.

## 12. IA y endurecimiento (entrega 19, 22-dic-2026)

Hecho:
- [x] IA propia en Java, sin servicios de pago: plan de partida, «¿Qué hago si…?», meta a igualdad de nivel, ficha con su examen y análisis de cada partida archivada. Se reentrena cada lunes y solo reemplaza al modelo anterior si no sale peor.
- [x] Nombres de poderes, unidades, edificios y mejoras en español e inglés (`components/gameNames.js`); fuera los efectos internos; ícono según lo que hace cada poder (la API no publica imágenes de poderes).
- [x] Límite de peticiones por visitante, tamaño máximo del cuerpo, cabeceras de seguridad y turnos para los cálculos pesados.
- [x] Corregido: el catálogo oficial de líderes nunca se cargaba; el chequeo de salud daba 503 sin correo configurado; `DESPLIEGUE.md` recomendaba una opción que permitía saltarse los límites de inicio de sesión.
- [x] `event-samples/` en `.gitignore` (tiene gamertags).

Falta:
- [ ] Revisar los nombres en español contra el juego y corregirlos en `gameNames.js`.
- [ ] Dejar correr el backend para que repase las partidas del último año: con eso la IA aprende de unidades y edificios (`ITEMS_BACKFILL=false` lo apaga).
- [ ] Opcional: conectar un modelo de lenguaje (`AI_LLM_*`, ver DESPLIEGUE.md). Antes, actualizar la política de privacidad.
- [ ] Cambiar la contraseña de Postgres antes de publicar.
- [ ] Pruebas automáticas del front (el backend tiene 190).
