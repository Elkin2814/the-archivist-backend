package com.thearchivist.api.integrity.infrastructure.haloApi;

import com.thearchivist.api.config.HaloApiGate;
import com.thearchivist.api.config.HaloApiProperties;
import com.thearchivist.api.integrity.domain.ports.out.MatchEventsClientPort;
import com.thearchivist.api.player.domain.exceptions.HaloApiTransientException;
import com.thearchivist.api.player.domain.exceptions.HaloApiUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Adaptador de salida hacia "Halo Wars 2 - Match Events" (GET /stats/hw2/matches/{matchId}/events), con la misma
 * llave y el mismo {@link HaloApiGate} que el resto.
 * <p>
 * Como el formato de los eventos no está documentado en público, con {@code archivist.events.dump-dir} se guardan
 * las primeras {@code archivist.events.dump-max} respuestas tal cual llegan, para revisar los nombres reales de los
 * campos. Por defecto no se guarda nada.
 */
@Component
public class HaloMatchEventsHttpClient implements MatchEventsClientPort {

    private static final Logger log = LoggerFactory.getLogger(HaloMatchEventsHttpClient.class);

    private final RestClient restClient;
    private final String apiKey;
    private final HaloApiGate gate;
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final String dumpDir;
    private final int dumpMax;
    private final AtomicInteger dumped = new AtomicInteger();

    public HaloMatchEventsHttpClient(HaloApiProperties properties, HaloApiGate gate,
                                     @Value("${archivist.events.dump-dir:}") String dumpDir,
                                     @Value("${archivist.events.dump-max:20}") int dumpMax,
                                     @Value("${archivist.events.read-timeout-seconds:90}") int readTimeoutSeconds) {
        this.apiKey = properties.key();
        this.gate = gate;
        this.dumpDir = dumpDir;
        this.dumpMax = dumpMax;
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        // Los eventos de una partida larga pesan varios MB: se les da más tiempo que al resto de endpoints.
        requestFactory.setReadTimeout(Duration.ofSeconds(readTimeoutSeconds));
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Accept", "application/json")
                .build();
    }

    @Override
    public Optional<FetchedEvents> fetchEvents(UUID matchId) {
        if (apiKey == null || apiKey.isBlank()) {
            throw HaloApiUnavailableException.noKey();
        }
        String body;
        try {
            body = request(matchId);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 404) return Optional.empty();
            throw gate.unavailable(status, e);
        } catch (RestClientException e) {
            // Sin DNS o sin conexión (red del usuario): no es culpa de la partida, no cuenta como intento.
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            if (root instanceof java.nio.channels.UnresolvedAddressException
                    || root instanceof java.net.UnknownHostException
                    || root instanceof java.net.ConnectException
                    || root instanceof java.net.http.HttpConnectTimeoutException) {
                throw new HaloApiUnavailableException(HaloApiUnavailableException.Reason.NETWORK,
                        "Sin conexión con la Halo API (" + rootMessage(e) + ")", e);
            }
            // Un corte de conexión o un tiempo agotado en ESTA petición no significa que la API esté caída (el resto
            // de endpoints puede responder bien): se anota el intento y se sigue con otra partida.
            throw new HaloApiTransientException("Falló la lectura de eventos de " + matchId + ": "
                    + e.getClass().getSimpleName() + " " + rootMessage(e), e);
        }
        if (body == null || body.isBlank()) return Optional.empty();
        dump(matchId, body);
        return Optional.of(new FetchedEvents(mapper.readTree(body), body.getBytes(StandardCharsets.UTF_8).length));
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName() + (root.getMessage() == null ? "" : ": " + root.getMessage());
    }

    private String request(UUID matchId) {
        gate.acquire();
        try {
            return call(matchId);
        } catch (ResourceAccessException e) {
            gate.acquire();
            return call(matchId);
        }
    }

    private String call(UUID matchId) {
        return restClient.get()
                .uri("/stats/hw2/matches/{matchId}/events", matchId)
                .header("Ocp-Apim-Subscription-Key", apiKey)
                .retrieve()
                .body(String.class);
    }

    private void dump(UUID matchId, String body) {
        if (dumpDir == null || dumpDir.isBlank() || dumped.get() >= dumpMax) return;
        try {
            Path dir = Path.of(dumpDir);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(matchId + ".json"), body, StandardCharsets.UTF_8);
            dumped.incrementAndGet();
        } catch (IOException e) {
            log.warn("No se pudo guardar la muestra de eventos de {}: {}", matchId, e.getMessage());
        }
    }
}
