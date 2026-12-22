package com.thearchivist.api.player.domain.exceptions;

/**
 * La Halo API no se pudo usar: caída, límite de llamadas, llave inválida o sin configurar.
 * {@link #reason()} dice cuál de esos casos fue, para que quien consulta (y el log) no tenga que adivinar.
 */
public class HaloApiUnavailableException extends RuntimeException {

    /** Motivo grueso del fallo. El código no revela nada sensible: nunca incluye la llave ni la URL. */
    public enum Reason {
        /** No hay llave configurada (HALO_API_KEY vacía). */
        NO_KEY("no_key"),
        /** La API respondió 401 o 403: la llave no sirve. */
        KEY_REJECTED("key_rejected"),
        /** La API respondió 429: se superó el límite de llamadas. */
        RATE_LIMITED("rate_limited"),
        /** No hubo conexión (sin DNS, sin red o tiempo de conexión agotado). */
        NETWORK("network"),
        /** El servidor de la API falló (5xx) o respondió algo inesperado. */
        UPSTREAM("upstream"),
        OTHER("other");

        private final String code;

        Reason(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final Reason reason;

    public HaloApiUnavailableException(String message) {
        this(Reason.OTHER, message, null);
    }

    public HaloApiUnavailableException(String message, Throwable cause) {
        this(Reason.OTHER, message, cause);
    }

    public HaloApiUnavailableException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    /** No hay llave configurada; el mensaje dice qué variable revisar. */
    public static HaloApiUnavailableException noKey() {
        return new HaloApiUnavailableException(Reason.NO_KEY,
                "La llave de la Halo API no está configurada (propiedad halo.api.key / variable HALO_API_KEY)", null);
    }

    public Reason reason() {
        return reason;
    }
}
