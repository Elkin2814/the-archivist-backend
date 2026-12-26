package com.thearchivist.api.ai;

import com.thearchivist.api.ai.domain.models.Advice.Intent;
import com.thearchivist.api.ai.domain.models.Advice.Understood;
import com.thearchivist.api.ai.domain.services.QuestionParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestionParserTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "mi aliado abandonó la partida, ¿qué puedo hacer? | ALLY_LEFT",
            "El aliado Forge abandono la partida, que puedo hacer? | ALLY_LEFT",
            "se fue mi compañero al minuto 6 | ALLY_LEFT",
            "my teammate left at minute 8 what do I do | ALLY_LEFT",
            "Un enemigo se desconectó, ¿cómo aprovecho? | ENEMY_LEFT",
            "one opponent quit, now what? | ENEMY_LEFT",
            "voy perdiendo al minuto 10 | BEHIND",
            "me rushean con Voridus, ayuda | BEHIND",
            "perdí todo mi ejército | BEHIND",
            "we are losing badly, how do we come back? | BEHIND",
            "vamos ganando 3v3 cómo cierro la partida | AHEAD",
            "¿cómo le gano a Yapyap? | COUNTER",
            "how do I beat Atriox in 1v1 | COUNTER",
            "contra Cutter y Anders en 2v2 | COUNTER",
            "¿cuándo subo a tech 2? | TECH",
            "cómo empiezo con Decimus | OPENING",
            "qué poderes uso con Isabel | POWERS",
            "¿qué líder me recomiendas para 2v2? | PICK",
            "best leaders for 3v3 | PICK",
            "cómo mejoro mi economía | ECONOMY",
            "Forge | OPENING",
            "hola | UNKNOWN",
            "cuéntame un chiste | UNKNOWN"
    })
    void understandsWhatIsBeingAsked(String question, Intent expected) {
        assertEquals(expected, QuestionParser.parse(question).intent(), question);
    }

    @Test
    void tellsMeFromAlliesAndEnemies() {
        Understood u = QuestionParser.parse("Soy Forge, mi aliado es Cutter y juego contra Yapyap y Voridus en 2v2, minuto 7");
        assertEquals(7, u.me());
        assertEquals(List.of(1), u.allies());
        assertEquals(List.of(14, 16), u.enemies());
        assertEquals(2, u.teamSize());
        assertEquals(7, u.minute());
    }

    @Test
    void losingInOneThingIsNotLosingInEverything() {
        Understood eco = QuestionParser.parse("mi aliado Forge abandonó al minuto 9 y vamos perdiendo en economía");
        assertEquals(-1, eco.economy());
        assertEquals(0, eco.army());
        Understood army = QuestionParser.parse("we are way behind in units");
        assertEquals(0, army.economy());
        assertEquals(-2, army.army());
        Understood all = QuestionParser.parse("vamos perdiendo");
        assertEquals(-1, all.economy());
        assertEquals(-1, all.army());
    }

    @Test
    void theLeaverIsWhoeverIsClosestToTheVerb() {
        Understood ally = QuestionParser.parse("mi aliado Jerome se fue y los enemigos nos atacan");
        assertTrue(ally.allyLeft());
        assertFalse(ally.enemyLeft());
        assertEquals(List.of(9), ally.allies());
        Understood enemy = QuestionParser.parse("nos ganaban pero el rival Johnson abandonó");
        assertTrue(enemy.enemyLeft());
        assertFalse(enemy.allyLeft());
    }

    @Test
    void toleratesTyposAccentsAndTwoWordNames() {
        assertEquals(14, QuestionParser.parse("como venzo contra yap yap").enemies().get(0));
        assertEquals(1, QuestionParser.parse("como venzo contra yap yap").enemies().size());
        assertEquals(List.of(16), QuestionParser.parse("contra Vóridus").enemies());
        assertEquals(List.of(8), QuestionParser.parse("ganarle a kinzano").enemies());
        assertEquals(6, QuestionParser.parse("juego con el Maestro de Naves").me());
    }

    @Test
    void readsHowTheMatchIsGoing() {
        assertEquals(-2, QuestionParser.parse("voy muy atrás al minuto 9").economy());
        Understood army = QuestionParser.parse("perdí mi ejército al minuto 8");
        assertEquals(-1, army.army());
        assertEquals(0, army.economy());
        Understood eco = QuestionParser.parse("me quedé sin recursos");
        assertEquals(-1, eco.economy());
        assertEquals(0, eco.army());
    }

    @Test
    void commonWordsAreNotLeaders() {
        for (String s : List.of("fuerza", "atras", "colina", "antes", "serie", "forja", "partida", "minuto", "ordenes")) {
            Understood u = QuestionParser.parse("que hago con la " + s);
            assertNull(u.me(), s);
            assertTrue(u.enemies().isEmpty(), s);
        }
    }

    @Test
    void neverFailsWithStrangeInput() {
        for (String s : new String[]{null, "", "   ", "😀😀", "<script>alert(1)</script>", "'; DROP TABLE matches;--", "a".repeat(5000), "99v99 minuto 999", "1v3"}) {
            assertEquals(Understood.class, QuestionParser.parse(s).getClass());
        }
        assertNull(QuestionParser.parse("minuto 999").minute());
    }
}
