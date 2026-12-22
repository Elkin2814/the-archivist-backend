package com.thearchivist.api.matchdetail.domain.services;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Nombre presentable para un identificador interno del juego cuando la Metadata no lo conoce:
 * {@code unsc_inf_generic_marine} → "Marine", {@code UnscRollingEconomy2} → "Rolling Economy II".
 */
public final class ObjectNameFormatter {

    private static final Set<String> FACTION = Set.of("unsc", "cov", "for", "banished");
    private static final Set<String> STRUCTURAL = Set.of(
            "bldg", "inf", "veh", "air", "tech", "gp", "hook", "fx", "pow", "vfx", "generic", "mp", "proc");
    private static final String[] ROMAN = {"", "", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    private ObjectNameFormatter() {
    }

    public static String humanize(String id) {
        if (id == null || id.isBlank()) return "";
        List<String> words = new ArrayList<>();
        for (String token : id.trim().split("_+")) {
            for (String word : token.split("(?<=[a-z])(?=[A-Z])|(?<=[A-Za-z])(?=\\d)|(?<=\\d)(?=[A-Za-z])")) {
                if (!word.isEmpty()) words.add(word);
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            String lower = word.toLowerCase();
            if (i == 0 && FACTION.contains(lower)) continue;
            if (STRUCTURAL.contains(lower)) continue;
            if (word.chars().allMatch(Character::isDigit)) {
                int n = Integer.parseInt(word.length() > 3 ? word.substring(0, 3) : word);
                boolean last = i == words.size() - 1 || words.subList(i + 1, words.size()).stream()
                        .allMatch(w -> STRUCTURAL.contains(w.toLowerCase()));
                if (n <= 1 || !last) continue;
                out.add(n < ROMAN.length ? ROMAN[n] : String.valueOf(n));
                continue;
            }
            out.add(word.equals(lower) ? Character.toUpperCase(word.charAt(0)) + word.substring(1) : word);
        }
        return out.isEmpty() ? id : String.join(" ", out);
    }
}
