package com.thearchivist.api.ai.infrastructure.controllers;

import com.thearchivist.api.ai.domain.models.Advice;
import com.thearchivist.api.ai.domain.ports.in.AdvisorUseCase;
import com.thearchivist.api.ai.domain.services.QuestionParser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Guías y consejos de la IA. Todo sale de lo aprendido con partidas anónimas; ninguna ruta recibe ni devuelve gamertags.
 * Cuando no hay modelo (o no hay datos para lo pedido) responde 204.
 */
@RestController
@RequestMapping("/ai")
public class AiController {

    public record AskRequest(@NotBlank @Size(max = QuestionParser.MAX_LENGTH) String question,
                             @Size(max = 5) String lang, @Min(1) @Max(3) Integer size, @Min(1) @Max(90) Integer minute,
                             @Min(1) @Max(16) Integer me, @Size(max = 3) List<@Min(1) @Max(16) Integer> allies,
                             @Size(max = 3) List<@Min(1) @Max(16) Integer> enemies) {}

    private static final CacheControl SHARED = CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic();

    private final AdvisorUseCase advisor;

    public AiController(AdvisorUseCase advisor) {
        this.advisor = advisor;
    }

    /** Ficha técnica: con cuántas partidas aprendió, de qué fechas y cómo le fue en el examen. */
    @GetMapping("/model")
    public ResponseEntity<Advice.ModelCard> model() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic()).body(advisor.card());
    }

    /** Líderes ordenados por su efecto a igualdad de nivel. {@code mode}: 3 guerra, 6 Blitz. */
    @GetMapping("/leaders")
    public ResponseEntity<List<Advice.LeaderNote>> leaders(@RequestParam(defaultValue = "3") int mode,
                                                           @RequestParam(defaultValue = "3") @Min(1) @Max(3) int size) {
        return ResponseEntity.ok().cacheControl(SHARED).body(advisor.ranking(mode(mode), size));
    }

    /** Líderes, parejas, enfrentamientos, mapas y aperturas, todo a igualdad de nivel. */
    @GetMapping("/meta")
    public ResponseEntity<Advice.Meta> meta(@RequestParam(defaultValue = "3") int mode,
                                            @RequestParam(defaultValue = "3") @Min(1) @Max(3) int size) {
        return found(advisor.meta(mode(mode), size));
    }

    /** Plan para una composición. {@code me} es mi líder; {@code allies} (sin contarme) y {@code enemies} van separados por comas. */
    @GetMapping("/plan")
    public ResponseEntity<Advice.Plan> plan(@RequestParam(defaultValue = "3") int mode,
                                            @RequestParam(defaultValue = "3") @Min(1) @Max(3) int size,
                                            @RequestParam(required = false) @Min(1) @Max(16) Integer me,
                                            @RequestParam(required = false) @Size(max = 3) List<@Min(1) @Max(16) Integer> allies,
                                            @RequestParam(required = false) @Size(max = 3) List<@Min(1) @Max(16) Integer> enemies,
                                            @RequestParam(required = false) @Size(max = 255) String map,
                                            @RequestParam(defaultValue = "0") @Min(-2) @Max(2) int skill) {
        return found(advisor.plan(mode(mode), size, me, allies, enemies, map, skill));
    }

    /** Probabilidad y qué suele ayudar en una situación. {@code economy}, {@code army} y {@code tech}: −2 (mucho menos) a 2. */
    @GetMapping("/situation")
    public ResponseEntity<Advice.Situation> situation(@RequestParam(defaultValue = "3") @Min(1) @Max(3) int size,
                                                      @RequestParam @Min(1) @Max(90) int minute,
                                                      @RequestParam(defaultValue = "0") @Min(-2) @Max(2) int economy,
                                                      @RequestParam(defaultValue = "0") @Min(-2) @Max(2) int army,
                                                      @RequestParam(defaultValue = "0") @Min(-2) @Max(2) int tech,
                                                      @RequestParam(defaultValue = "false") boolean allyLeft,
                                                      @RequestParam(defaultValue = "false") boolean enemyLeft) {
        return found(advisor.situation(size, minute, economy, army, tech, allyLeft, enemyLeft));
    }

    /** Pregunta escrita en español o inglés, con lo que ya esté elegido en pantalla. No se guarda. */
    @PostMapping("/ask")
    public ResponseEntity<Advice.Answer> ask(@Valid @RequestBody AskRequest body) {
        return advisor.ask(body.question(), "en".equals(body.lang()) ? "en" : "es",
                        new AdvisorUseCase.Context(body.size(), body.minute(), body.me(), body.allies(), body.enemies()))
                .map(a -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(a))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** Cómo se ganó una partida archivada: probabilidad por minuto, vuelcos y comparación con quienes ganan. */
    @GetMapping("/matches/{matchId}/story")
    public ResponseEntity<Advice.Story> story(@PathVariable UUID matchId) {
        return found(advisor.story(matchId));
    }

    private static <T> ResponseEntity<T> found(Optional<T> value) {
        return value.map(v -> ResponseEntity.ok().cacheControl(SHARED).body(v)).orElseGet(() -> ResponseEntity.noContent().build());
    }

    private static int mode(int mode) {
        if (mode != 3 && mode != 6) throw new IllegalArgumentException("mode debe ser 3 (guerra) o 6 (Blitz)");
        return mode;
    }
}
