package com.thearchivist.api.config;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cuántas peticiones puede hacer cada visitante por minuto. Ventana fija en memoria: suficiente para una sola instancia
 * y para lo que se busca (que nadie sature la base ni gaste la cuota de la Halo API), no para facturar.
 */
final class RequestGuard {

    private record Window(long minute, int count) {}

    private static final int MAX_VISITORS = 50_000;

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    RequestGuard(Clock clock) {
        this.clock = clock;
    }

    /** Cuenta una petición. Devuelve 0 si puede pasar, o los segundos que faltan para volver a intentarlo. */
    int retryAfter(String key, int limitPerMinute) {
        long now = clock.millis();
        long minute = now / 60_000;
        if (windows.size() > MAX_VISITORS) windows.values().removeIf(w -> w.minute() < minute);
        // Ni limpiando cabe: es un ataque con muchísimas direcciones. Se empieza de cero antes que agotar la memoria.
        if (windows.size() > MAX_VISITORS) windows.clear();
        Window w = windows.compute(key, (k, old) -> old == null || old.minute() != minute
                ? new Window(minute, 1) : new Window(minute, Math.min(old.count() + 1, Integer.MAX_VALUE - 1)));
        return w.count() <= limitPerMinute ? 0 : (int) Math.max(1, 60 - (now / 1000) % 60);
    }

    /** En IPv6 cada casa recibe un bloque /64 completo: se cuenta el bloque, no cada dirección. */
    static String visitor(String ip) {
        if (ip == null) return "?";
        if (ip.indexOf(':') < 0) return ip;
        try {
            byte[] b = java.net.InetAddress.getByName(ip).getAddress();   // siempre es un número: no consulta DNS
            if (b.length != 16) return java.net.InetAddress.getByAddress(b).getHostAddress();
            StringBuilder sb = new StringBuilder("v6:");
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", b[i]));
            return sb.toString();
        } catch (java.net.UnknownHostException e) {
            return ip;
        }
    }
}
