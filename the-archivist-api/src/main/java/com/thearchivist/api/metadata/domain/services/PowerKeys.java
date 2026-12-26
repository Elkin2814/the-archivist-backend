package com.thearchivist.api.metadata.domain.services;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Los eventos nombran cada nivel de un poder por separado ("UnscLotusMines1_MP", "UnscLotusMines2_MP") y además emiten
 * efectos internos que el jugador no lanza (pulsos, bonificaciones). Aquí se juntan los niveles en una familia
 * ("unsclotusmines") y se descartan los efectos internos.
 */
public final class PowerKeys {

    /** Efectos que acompañan a un poder de verdad y que contaban como si fueran otro. */
    private static final Set<String> INTERNAL = Set.of(
            "unsclurebeaconproc", "jerome_victorymine_inspiration", "jerome_salvo_inspiration", "grunthustleheal",
            "grunthustleinvulnerability", "covambushgrunts", "covresourcecontrolprocmines", "covextractionheal",
            "unbrk_lichassaultbase", "unbrk_lichcall", "stasisprojectileeffect", "massstasisprojectileeffect",
            "corruptbomb", "serina_cryostorm_extended", "lekgolowormbuffult", "unstableconcoctionproc",
            "rmunstableconcoctionproc", "rmstasisprojectileeffect", "johnsonempblast1procbuff",
            "johnsonempblast2procbuff", "hookrepair", "covcpgn04lasersstrong", "covcpgn04suppliesdrop",
            "skullboombuffproc", "skullfirestarterbuffproc", "skullboxdrop");

    private PowerKeys() {}

    public static String family(String powerKey) {
        String k = powerKey.trim().toLowerCase(Locale.ROOT);
        if (k.endsWith("_mp")) k = k.substring(0, k.length() - 3);
        int end = k.length();
        while (end > 0 && Character.isDigit(k.charAt(end - 1))) end--;
        if (end > 0 && end < k.length() && k.charAt(end - 1) == '_') end--;
        return end == 0 ? k : k.substring(0, end);
    }

    /** Las claves con las que la Metadata puede nombrar a una familia: ella misma o su primer nivel. */
    public static List<String> lookup(String powerKey) {
        String family = family(powerKey);
        return List.of(family, family + "1", family + "1_mp", family + "_mp", family + "_1", family + "_1_mp");
    }

    /** "LOTUS MINE I" → "LOTUS MINE". */
    public static String withoutLevel(String name) {
        return name == null ? null : name.replaceFirst("\\s+I{1,3}$", "");
    }

    /** True si es un efecto del juego y no un poder que el jugador haya decidido lanzar. */
    public static boolean internal(String family) {
        return INTERNAL.contains(family);
    }
}
