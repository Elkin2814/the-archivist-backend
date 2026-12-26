package com.thearchivist.api.ai;

import com.sun.net.httpserver.HttpServer;
import com.thearchivist.api.ai.infrastructure.llm.ChatWriterAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El redactor opcional contra un servidor local que imita a un proveedor compatible con OpenAI. */
class ChatWriterAdapterTest {

    private HttpServer server;
    private final AtomicReference<String> received = new AtomicReference<>("");
    private final AtomicReference<String> auth = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply = "{\"choices\":[{\"message\":{\"content\":\" Protege tu economía. \"}}]}";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ChatWriterAdapter writer(int limit) {
        return new ChatWriterAdapter("http://localhost:" + server.getAddress().getPort() + "/v1/", "modelo", "clave", limit, Clock.systemUTC());
    }

    @Test
    void sendsQuestionAndDataAndCleansTheAnswer() {
        assertEquals(Optional.of("Protege tu economía."), writer(5).write("se fue mi aliado", "es", "{\"chance\":8.5}"));
        assertTrue(received.get().contains("se fue mi aliado") && received.get().contains("8.5"));
        assertEquals("Bearer clave", auth.get());
    }

    @Test
    void aBrokenProviderNeverBreaksTheAnswer() {
        status = 500;
        assertTrue(writer(5).write("x", "es", "{}").isEmpty());
        status = 200;
        reply = "{\"otra\":1}";
        assertTrue(writer(5).write("x", "es", "{}").isEmpty());
    }

    @Test
    void stopsAtTheDailyLimit() {
        ChatWriterAdapter writer = writer(1);
        assertTrue(writer.write("x", "es", "{}").isPresent());
        assertTrue(writer.write("x", "es", "{}").isEmpty());
    }

    @Test
    void isOffWithoutConfiguration() {
        ChatWriterAdapter off = new ChatWriterAdapter("", "", "", 5, Clock.systemUTC());
        assertFalse(off.enabled());
        assertTrue(off.write("x", "es", "{}").isEmpty());
    }
}
