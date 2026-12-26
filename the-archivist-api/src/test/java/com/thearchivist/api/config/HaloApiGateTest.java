package com.thearchivist.api.config;

import com.thearchivist.api.player.domain.exceptions.HaloApiTransientException;
import com.thearchivist.api.player.domain.exceptions.HaloApiUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HaloApiGateTest {

    private static RestClientResponseException http(int status, String retryAfter) {
        HttpHeaders headers = new HttpHeaders();
        if (retryAfter != null) headers.add("Retry-After", retryAfter);
        return new RestClientResponseException("HTTP " + status, status, "x", headers, null, null);
    }

    @Test
    void callsAreSpacedByTheMinimumInterval() {
        HaloApiGate gate = new HaloApiGate(80);
        long start = System.nanoTime();
        gate.acquire();
        gate.acquire();
        gate.acquire();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        // La primera pasa sin espera; las otras dos esperan 80 ms cada una.
        assertTrue(elapsedMs >= 150, "esperado >= 150 ms, fue " + elapsedMs);
    }

    @Test
    void zeroIntervalNeverWaits() {
        HaloApiGate gate = new HaloApiGate(0);
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) gate.acquire();
        assertTrue((System.nanoTime() - start) / 1_000_000 < 500);
    }

    @Test
    void backoffDelaysTheNextCallForEveryone() {
        HaloApiGate gate = new HaloApiGate(0);
        gate.acquire();
        gate.backoff(Duration.ofMillis(250));
        long start = System.nanoTime();
        gate.acquire();
        long waitedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(waitedMs >= 200, "esperado >= 200 ms, fue " + waitedMs);
    }

    @Test
    void aLongPauseFailsAtOnceInsteadOfMakingPeopleWait() {
        HaloApiGate gate = new HaloApiGate(0);
        gate.unavailable(429, http(429, "7200"));   // cuota agotada: la API pide dos horas
        long start = System.nanoTime();
        HaloApiUnavailableException e = org.junit.jupiter.api.Assertions.assertThrows(HaloApiUnavailableException.class, gate::acquire);
        assertEquals(HaloApiUnavailableException.Reason.RATE_LIMITED, e.reason());
        assertTrue((System.nanoTime() - start) / 1_000_000 < 500);
    }

    @Test
    void retryAfterIsReadFromTheHeaderAndDefaultsWhenMissingOrInvalid() {
        assertEquals(Duration.ofSeconds(7), HaloApiGate.retryAfter(http(429, "7")));
        assertEquals(Duration.ofSeconds(15), HaloApiGate.retryAfter(http(429, null)));
        assertEquals(Duration.ofSeconds(15), HaloApiGate.retryAfter(http(429, "Wed, 21 Oct 2026 07:28:00 GMT")));
        assertEquals(Duration.ofSeconds(15), HaloApiGate.retryAfter(http(429, "0")));
    }

    @Test
    void errorsAreTranslatedWithoutExposingTechnicalDetailsAsStatus() {
        HaloApiGate gate = new HaloApiGate(0);
        HaloApiUnavailableException keyError = gate.unavailable(401, http(401, null));
        assertTrue(keyError.getMessage().contains("HALO_API_KEY"));
        assertTrue(gate.unavailable(503, http(503, null)).getMessage().contains("503"));
    }

    @Test
    void everyFailureCarriesAReasonSoItCanBeDiagnosedWithoutTheLog() {
        HaloApiGate gate = new HaloApiGate(0);
        assertEquals(HaloApiUnavailableException.Reason.KEY_REJECTED, gate.unavailable(401, http(401, null)).reason());
        assertEquals(HaloApiUnavailableException.Reason.KEY_REJECTED, gate.unavailable(403, http(403, null)).reason());
        assertEquals(HaloApiUnavailableException.Reason.RATE_LIMITED, gate.unavailable(429, http(429, "1")).reason());
        assertEquals(HaloApiUnavailableException.Reason.UPSTREAM, gate.unavailable(503, http(503, null)).reason());
        assertEquals(HaloApiUnavailableException.Reason.UPSTREAM, gate.unavailable(418, http(418, null)).reason());
        assertEquals(HaloApiUnavailableException.Reason.NO_KEY, HaloApiUnavailableException.noKey().reason());
        assertEquals("no_key", HaloApiUnavailableException.noKey().reason().code());
        assertEquals(HaloApiUnavailableException.Reason.OTHER, new HaloApiUnavailableException("x").reason());
    }

    @Test
    void theResponseBodyIsSummarisedInOneShortLineForTheLog() {
        HttpHeaders headers = new HttpHeaders();
        String text = "Out of call volume quota.\n   Quota will be replenished in 02:10:00. " + "x".repeat(400);
        RestClientResponseException withBody = new RestClientResponseException("HTTP 429", 429, "x", headers,
                text.getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.UTF_8);
        String snippet = HaloApiGate.bodySnippet(withBody);
        assertTrue(snippet.startsWith("Out of call volume quota. Quota will be replenished in 02:10:00."), snippet);
        assertFalse(snippet.contains("\n"));
        assertTrue(snippet.length() <= 201, "largo " + snippet.length());
        assertEquals("(sin cuerpo)", HaloApiGate.bodySnippet(http(500, null)));
    }

    @Test
    void serverErrorsAreTransientButKeyAndRateLimitErrorsAreNot() {
        HaloApiGate gate = new HaloApiGate(0);
        for (int status : new int[]{500, 502, 503, 504}) {
            assertTrue(gate.unavailable(status, http(status, null)) instanceof HaloApiTransientException, "HTTP " + status);
        }
        assertFalse(gate.unavailable(401, http(401, null)) instanceof HaloApiTransientException);
        assertFalse(gate.unavailable(429, http(429, "1")) instanceof HaloApiTransientException);
    }
}
