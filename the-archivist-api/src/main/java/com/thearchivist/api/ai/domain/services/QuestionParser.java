package com.thearchivist.api.ai.domain.services;

import com.thearchivist.api.ai.domain.models.Advice.Intent;
import com.thearchivist.api.ai.domain.models.Advice.Understood;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entiende preguntas escritas en español o inglés sobre una partida: "mi aliado Forge abandonó al minuto 8, ¿qué hago?".
 * <p>
 * No necesita un modelo de lenguaje: el dominio es pequeño (16 líderes, minutos, tamaños de equipo y una docena de
 * situaciones). Tolera tildes, mayúsculas y errores de tecleo en los nombres. Lo que no se diga queda en nulo y lo
 * completa el contexto que la persona ya eligió en la pantalla.
 */
public final class QuestionParser {

    public static final int MAX_LENGTH = 300;

    private static final Map<String, Integer> LEADERS = new LinkedHashMap<>();

    static {
        name(1, "cutter", "cuter");
        name(2, "isabel", "isabela");
        name(3, "anders", "andres", "ellen");
        name(4, "decimus", "decimo");
        name(5, "atriox");
        name(6, "shipmaster", "naves", "sm");
        name(7, "forge");
        name(8, "kinsano", "morgan");
        name(9, "jerome", "jeronimo", "jerom");
        name(10, "arbiter", "inquisidor", "arbitro");
        name(11, "johnson", "jonson");
        name(12, "colony", "colonia", "lekgolo", "lekgolos", "hunters");
        name(13, "serina", "serena");
        name(14, "yapyap", "yap", "yapyaps");
        name(15, "pavium", "pavion");
        name(16, "voridus", "boridus");
    }

    private static final Pattern SIZE = Pattern.compile("\\b([123])\\s*(?:v|vs|x|contra)\\s*([123])\\b");
    private static final Pattern MINUTE = Pattern.compile(
            "\\b(?:minuto|minutos|min|minute|minutes|mins)\\s*(\\d{1,2})\\b|\\b(\\d{1,2})\\s*(?:minuto|minutos|min|minute|minutes|mins)\\b|\\b(\\d{1,2}):[0-5]\\d\\b");

    private static final Pattern LEFT = words("abandono", "abandona", "abandonaron", "abandonado", "se fue", "se va", "se fueron",
            "se salio", "se sale", "salio de la partida", "se desconecto", "desconectado", "desconecto", "se cayo", "se rindio",
            "dejo la partida", "me dejo solo", "me dejaron solo", "left", "leaves", "leaver", "quit", "quits", "disconnected", "dropped",
            "rage quit", "ragequit", "afk", "dc", "resigned", "sin aliado", "un jugador menos", "un hombre menos", "down a player");
    private static final Pattern ENEMY = words("enemigo", "enemigos", "rival", "rivales", "oponente", "oponentes", "contrario", "contrarios",
            "enemy", "enemies", "opponent", "opponents");
    private static final Pattern ALLY = words("aliado", "aliados", "companero", "companeros", "mi equipo", "ally", "allies", "teammate",
            "teammates", "partner");
    private static final Pattern LOSING = words("perdiendo", "voy perdiendo", "vamos perdiendo", "atras", "abajo", "nos ganan", "me ganan",
            "me estan ganando", "remontar", "remonto", "dar la vuelta", "losing", "behind", "come back", "comeback", "turn it around", "desventaja");
    private static final Pattern WINNING = words("ganando", "voy ganando", "vamos ganando", "adelante", "ventaja", "cerrar la partida", "rematar",
            "winning", "ahead", "close out", "finish the game", "lead");
    private static final Pattern VERY = words("muy", "mucho", "demasiado", "destruido", "aplastando", "aplastan", "very", "way", "badly", "a lot", "crushed");
    private static final Pattern COUNTER = words("contra", "vencer", "vencerle", "ganarle", "le gano", "derrotar", "counter", "counterear", "contrarrestar",
            "frenar", "beat", "against", "versus", "vs", "stop", "defeat", "deal with", "me enfrento", "enfrentar");
    private static final Pattern OPENING = words("apertura", "abrir", "empezar", "empiezo", "inicio", "comenzar", "comienzo", "primeros minutos",
            "build order", "orden de construccion", "opening", "opener", "start", "early game", "first minutes");
    private static final Pattern TECH = words("tech", "tecnologia", "tecnologico", "tier", "t2", "t3", "nivel 2", "nivel 3", "generador", "generadores",
            "subir de nivel", "tech up");
    private static final Pattern ECONOMY = words("economia", "recursos", "suministros", "energia", "expandir", "expandirme", "expansion", "bases", "economy",
            "eco", "resources", "supplies", "power", "expand", "income", "ingreso");
    private static final Pattern ARMY = words("ejercito", "unidades", "tropas", "poblacion", "army", "units", "troops", "population", "pop");
    private static final Pattern POWERS = words("poder", "poderes", "habilidad", "habilidades", "powers", "leader power", "leader powers", "abilities", "puntos de mando");
    private static final Pattern PICK = words("que lider", "cual lider", "mejor lider", "mejores lideres", "elegir", "escoger", "elijo", "escojo",
            "composicion", "which leader", "best leader", "best leaders", "tier list", "pick", "composition", "lineup", "meta");
    private static final Pattern RUSH = words("rush", "rushean", "rushea", "me atacan", "atacan temprano", "ataque temprano", "presion temprana", "rushed", "early attack",
            "early pressure", "being attacked");
    private static final Pattern LACK = words("sin", "poca", "poco", "pocos", "pocas", "perdi", "perdimos", "me falta", "faltan", "menos", "no tengo", "me quede", "baja",
            "lost", "no", "low", "less", "fewer", "out of", "lack", "without", "short on", "wiped");
    private static final Pattern PLENTY = words("mas", "mucha", "muchos", "muchas", "mejor", "more", "better", "bigger", "plenty", "superior", "extra");

    /** "Vamos perdiendo en economía" habla solo de la economía; "vamos perdiendo", de todo. */
    private static final String SCOPE = "\\b(?:perdiendo|atras|abajo|desventaja|ganando|adelante|ventaja|losing|behind|ahead|winning|lead)"
            + "\\s+(?:en|de|in|on)\\s+(?:la\\s+|el\\s+|los\\s+|the\\s+|our\\s+|nuestra\\s+)?";
    private static final Pattern ONLY_ECONOMY = Pattern.compile(SCOPE + "(?:economia|recursos|suministros|energia|ingreso|ingresos|economy|eco|resources|supplies|income)\\b");
    private static final Pattern ONLY_ARMY = Pattern.compile(SCOPE + "(?:ejercito|unidades|tropas|poblacion|army|units|troops|population|pop)\\b");

    private static final Pattern BEFORE_ENEMY = Pattern.compile("(?:contra|vs|versus|against|beat|enemigo|enemigos|rival|rivales|enemy|enemies|opponent|opponents"
            + "|vencer a|ganarle a|le gano a|derrotar a|frenar a|counter|enfrento a|enfrentar a|counterear a|del|the)\\s+(?:es\\s+|son\\s+|un\\s+|una\\s+|a\\s+|al\\s+|is\\s+|el\\s+|la\\s+|maestro de\\s+)*$");
    private static final Pattern BEFORE_ALLY = Pattern.compile("(?:aliado|aliados|companero|companeros|ally|allies|teammate|teammates|partner)\\s+(?:es\\s+|son\\s+|un\\s+|is\\s+|el\\s+|la\\s+|maestro de\\s+)*$");
    private static final Pattern BEFORE_ME = Pattern.compile("(?:soy|juego|jugando|uso|usando|juego con|jugando con|i am|im|i m|i play|playing|as|using|con|with|para|for|de)\\s+(?:a\\s+|un\\s+|el\\s+|la\\s+|como\\s+|as\\s+|con\\s+|with\\s+|maestro de\\s+)*$");

    private QuestionParser() {}

    public static Understood parse(String question) {
        String q = normalize(question);
        Integer size = null;
        Matcher sm = SIZE.matcher(q);
        if (sm.find()) size = Math.min(3, Math.max(sm.group(1).charAt(0) - '0', sm.group(2).charAt(0) - '0'));
        String rest = sm.replaceAll(" ");
        Integer minute = null;
        Matcher mm = MINUTE.matcher(rest);
        if (mm.find()) {
            for (int g = 1; g <= 3; g++) if (mm.group(g) != null) minute = Integer.parseInt(mm.group(g));
            if (minute != null && (minute < 1 || minute > 90)) minute = null;
        }

        Integer me = null;
        List<Integer> allies = new ArrayList<>();
        List<Integer> enemies = new ArrayList<>();
        List<Integer> loose = new ArrayList<>();
        char last = ' ';
        int lastEnd = -1;
        for (Mention m : mentions(rest)) {
            String before = rest.substring(0, m.start);
            char role;
            // "contra Forge y Cutter": el segundo hereda el papel del primero.
            String between = lastEnd < 0 ? "" : rest.substring(lastEnd, m.start).trim();
            if (last != ' ' && (between.isEmpty() || between.matches("(?:y|e|and|con|o|or)(?: (?:el|la|a|maestro de))?"))) role = last;
            else if (BEFORE_ALLY.matcher(before).find()) role = 'A';
            else if (BEFORE_ENEMY.matcher(before).find()) role = 'E';
            else if (BEFORE_ME.matcher(before).find()) role = 'M';
            else role = '?';
            switch (role) {
                case 'A' -> allies.add(m.leader);
                case 'E' -> enemies.add(m.leader);
                case 'M' -> {
                    if (me == null) me = m.leader;
                    else allies.add(m.leader);
                }
                default -> loose.add(m.leader);
            }
            last = role;
            lastEnd = m.end;
        }

        boolean left = LEFT.matcher(rest).find();
        boolean enemyLeft = left && leaverIsEnemy(rest);
        boolean allyLeft = left && !enemyLeft;
        boolean losing = LOSING.matcher(rest).find();
        boolean winning = !losing && WINNING.matcher(rest).find();
        int very = VERY.matcher(rest).find() ? 2 : 1;
        boolean rush = RUSH.matcher(rest).find();
        boolean tech = TECH.matcher(rest).find();
        boolean economy = ECONOMY.matcher(rest).find();
        boolean army = ARMY.matcher(rest).find();
        boolean lack = LACK.matcher(rest).find();
        boolean plenty = !lack && PLENTY.matcher(rest).find();

        // Un líder suelto ("Yapyap?") es el rival si se habla de vencerlo; si alguien se fue, es quien se fue.
        for (int leader : loose) {
            if (allyLeft) allies.add(leader);
            else if (enemyLeft || COUNTER.matcher(rest).find()) enemies.add(leader);
            else if (me == null) me = leader;
            else enemies.add(leader);
        }

        int general = losing ? -very : winning ? very : 0;
        int eco = economy && (lack || plenty) ? (lack ? -very : very) : general;
        int arm = army && (lack || plenty) ? (lack ? -very : very) : rush ? -1 : general;
        // "Perdí mi ejército" no dice nada malo de la economía: solo se mueve lo que se menciona.
        if (general == 0 && economy && !army) arm = rush ? -1 : 0;
        if (general == 0 && army && !economy) eco = 0;

        if (general != 0 && economy != army) {
            if (ONLY_ECONOMY.matcher(rest).find()) {
                eco = general;
                arm = 0;
            } else if (ONLY_ARMY.matcher(rest).find()) {
                arm = general;
                eco = 0;
            }
        }

        Intent intent;
        if (allyLeft) intent = Intent.ALLY_LEFT;
        else if (enemyLeft) intent = Intent.ENEMY_LEFT;
        else if (PICK.matcher(rest).find()) intent = Intent.PICK;
        else if (losing || rush) intent = Intent.BEHIND;
        else if (winning) intent = Intent.AHEAD;
        else if (!enemies.isEmpty() && COUNTER.matcher(rest).find()) intent = Intent.COUNTER;
        else if (tech) intent = Intent.TECH;
        else if (OPENING.matcher(rest).find()) intent = Intent.OPENING;
        else if (POWERS.matcher(rest).find()) intent = Intent.POWERS;
        else if (economy) intent = lack ? Intent.BEHIND : Intent.ECONOMY;
        else if (army) intent = lack ? Intent.BEHIND : Intent.ARMY;
        else if (!enemies.isEmpty()) intent = Intent.COUNTER;
        else if (me != null) intent = Intent.OPENING;
        else if (minute != null || size != null) intent = Intent.SITUATION;
        else intent = Intent.UNKNOWN;
        return new Understood(intent, size, minute, me, allies, enemies, allyLeft, enemyLeft, clamp(eco), clamp(arm), 0);
    }

    /** "El enemigo se fue" contra "mi aliado se fue y el enemigo ataca": manda lo que está más cerca, antes del verbo. */
    private static boolean leaverIsEnemy(String q) {
        Matcher left = LEFT.matcher(q);
        if (!left.find()) return false;
        String before = q.substring(0, left.start());
        int enemy = lastIndex(ENEMY, before);
        int ally = lastIndex(ALLY, before);
        if (enemy < 0 && ally < 0) {
            String after = q.substring(left.end());
            int e = firstIndex(ENEMY, after);
            int a = firstIndex(ALLY, after);
            return e >= 0 && (a < 0 || e < a) && after.substring(0, e).length() < 12;
        }
        return enemy > ally;
    }

    private static int lastIndex(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int at = -1;
        while (m.find()) at = m.start();
        return at;
    }

    private static int firstIndex(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.start() : -1;
    }

    // ------------------------------------------------------------------------------------------------ líderes

    private record Mention(int leader, int start, int end) {}

    private static List<Mention> mentions(String q) {
        List<Mention> out = new ArrayList<>();
        Matcher token = Pattern.compile("[a-z0-9]+").matcher(q);
        int previousEnd = -1;
        while (token.find()) {
            Integer leader = leader(token.group());
            if (leader == null) continue;
            // "yap yap" son dos palabras y un solo líder.
            if (leader == 14 && !out.isEmpty() && out.get(out.size() - 1).leader == 14 && token.start() - previousEnd <= 1) {
                Mention first = out.remove(out.size() - 1);
                out.add(new Mention(14, first.start, token.end()));
            } else {
                out.add(new Mention(leader, token.start(), token.end()));
            }
            previousEnd = token.end();
        }
        return out;
    }

    static Integer leader(String token) {
        Integer exact = LEADERS.get(token);
        if (exact != null) return exact;
        if (token.length() < 5) return null;
        int allowed = token.length() >= 8 ? 2 : 1;
        for (Map.Entry<String, Integer> e : LEADERS.entrySet()) {
            String name = e.getKey();
            if (name.length() < 5 || Math.abs(name.length() - token.length()) > allowed) continue;
            // La primera letra debe coincidir: evita confundir palabras comunes con un líder.
            if (name.charAt(0) == token.charAt(0) && distance(name, token) <= allowed) return e.getValue();
        }
        return null;
    }

    static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] row = new int[b.length() + 1];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int same = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                row[j] = Math.min(Math.min(row[j - 1], previous[j]) + 1, previous[j - 1] + same);
            }
            previous = row;
        }
        return previous[b.length()];
    }

    // --------------------------------------------------------------------------------------------------- piezas

    private static void name(int leader, String... names) {
        for (String n : names) LEADERS.put(n, leader);
    }

    private static Pattern words(String... options) {
        StringBuilder sb = new StringBuilder("\\b(?:");
        for (int i = 0; i < options.length; i++) sb.append(i == 0 ? "" : "|").append(Pattern.quote(options[i]));
        return Pattern.compile(sb.append(")\\b").toString());
    }

    static String normalize(String text) {
        if (text == null) return "";
        String cut = text.length() > MAX_LENGTH ? text.substring(0, MAX_LENGTH) : text;
        String plain = Normalizer.normalize(cut, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        return plain.replaceAll("[^a-z0-9:]+", " ").replaceAll("\\s+", " ").trim();
    }

    private static int clamp(int v) {
        return Math.max(-2, Math.min(2, v));
    }
}
