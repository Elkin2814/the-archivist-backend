# Despliegue de The Archivist (MVP)

## Backend (`the-archivist-api/.env`)

```properties
# Base de datos y Halo API (como ya los tienes)
DB_URL=jdbc:postgresql://...
DB_USERNAME=...
DB_PASSWORD=...
HALO_API_KEY=...

# Dirección pública del frontend (los correos llevan enlaces a ella) y orígenes permitidos
ARCHIVIST_WEB_URL=https://tu-dominio.com
CORS_ALLOWED_ORIGINS=https://tu-dominio.com

# Cookies de sesión: true en producción (HTTPS). En local con http://localhost: false
ARCHIVIST_COOKIE_SECURE=true

# Correo con una cuenta de Google
MAIL_HOST=smtp.gmail.com
MAIL_PORT=587
MAIL_USERNAME=tu.cuenta@gmail.com
MAIL_PASSWORD=xxxx xxxx xxxx xxxx      # contraseña de aplicación, NO la contraseña normal
MAIL_FROM=The Archivist <tu.cuenta@gmail.com>

# Pagos: none (no se cobra) o sandbox (pago de prueba, solo en local)
BILLING_PROVIDER=none
```

En local, para probar cuentas sin SMTP: `ARCHIVIST_COOKIE_SECURE=false`, `MAIL_LOG_LINKS=true` (los enlaces de
verificación y recuperación salen en el log) y `BILLING_PROVIDER=sandbox`.

### Contraseña de aplicación de Google
1. Activa la verificación en dos pasos en la cuenta de Google que enviará los correos.
2. En https://myaccount.google.com/apppasswords crea una contraseña de aplicación ("The Archivist").
3. Ponla en `MAIL_PASSWORD`. Gmail permite unos 500 correos al día; si crece, cambia a un servicio SMTP
   (Brevo, Amazon SES...) sin tocar código: solo cambian `MAIL_*`.

### Mismo dominio (recomendado)
Sirve el frontend y la API bajo el mismo dominio (por ejemplo `https://tu-dominio.com` y `/api` con un proxy
inverso). Así las cookies son de "primera parte" y no hay líos de CORS. Si la API va en otro subdominio, pon
`archivist.auth.cookie-domain=.tu-dominio.com`.

Detrás de un proxy (Nginx, Caddy, Render, Railway...), pon `FORWARD_HEADERS=native` para que los límites por visitante
usen su IP real. No uses `framework`: acepta la cabecera `X-Forwarded-For` que mande cualquiera, y con eso se saltan los
límites de inicio de sesión. Sin proxy, déjalo sin definir. El puerto 8080 no debe quedar abierto a internet.

### Límites y memoria
| Variable | Por defecto | Qué hace |
|---|---|---|
| `LIMIT_PER_MINUTE` | 300 | Peticiones por minuto de cada visitante |
| `LIMIT_COSTLY_PER_MINUTE` | 60 | Lo mismo para jugadores, partidas y preguntas a la IA |
| `STATS_MAX_CONCURRENT` | 3 | Cálculos pesados a la vez; el resto espera 8 s y recibe un 503 |

Con `-Xmx512m` el backend entero (incluido el entrenamiento semanal de la IA) cabe en unos 450 MB.

### IA
Aprende sola cada lunes de madrugada con las partidas de la base; trae un modelo ya entrenado, así que funciona desde el
primer arranque. No usa servicios de pago.

| Variable | Por defecto | Qué hace |
|---|---|---|
| `ITEMS_BACKFILL` | true | Repasa partidas del último año para aprender de unidades y edificios (gasta cuota de la Halo API) |
| `AI_LLM_BASE_URL`, `AI_LLM_MODEL`, `AI_LLM_API_KEY` | vacío | Opcional: un modelo de lenguaje compatible con OpenAI redacta las respuestas |
| `AI_LLM_DAILY_LIMIT` | 200 | Tope de respuestas redactadas al día |

Si activas el modelo de lenguaje, la pregunta del visitante se envía a ese proveedor: hay que decirlo en la política de
privacidad y cambiar el aviso de la página «¿Qué hago si…?».

## Frontend

```bash
pnpm build      # genera dist/
```
Variables en `.env.production` (ver `.env.example`): `VITE_API_URL=/api` y, cuando AdSense apruebe el sitio,
`VITE_ADSENSE_CLIENT` y `VITE_ADSENSE_SLOTS`. Publica también `ads.txt` en la raíz.

Encabezados recomendados en el servidor del frontend: HTTPS obligatorio (HSTS), `X-Content-Type-Options: nosniff`,
`Referrer-Policy: strict-origin-when-cross-origin` y una Content-Security-Policy que permita
`pagead2.googlesyndication.com` y `content.halocdn.com` (imágenes oficiales).

## Seguridad de las cuentas (resumen)
- Contraseñas con PBKDF2-HMAC-SHA256, 600.000 iteraciones y sal propia.
- Sesión en cookie HttpOnly + Secure + SameSite=Lax; el token se guarda solo como SHA-256 y rota cada 24 h. Si
  alguien reutiliza un token ya rotado, se cierran todas las sesiones de esa familia.
- Anti-CSRF (cookie + encabezado `X-CSRF-Token`) y chequeo de `Origin` en toda escritura.
- 5 intentos fallidos bloquean la cuenta 15 minutos; límites por IP y por correo en registro, login y recuperación.
- Registro y recuperación siempre responden igual: no revelan si un correo tiene cuenta.
- Solo se entra con el correo verificado; cambiar o recuperar la contraseña cierra las demás sesiones.
- Borrar la cuenta borra correo, sesiones, búsquedas y suscripción; los pagos quedan sin datos personales.
