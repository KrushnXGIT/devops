package io.driftwatch;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class HttpProvidersTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private String start(int status, String responseBody, AtomicReference<String> capturedBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (capturedBody != null) capturedBody.set(body);
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void openAiParsesCompletionAndSendsDeterministicParams() throws Exception {
        AtomicReference<String> sent = new AtomicReference<>();
        String base = start(200, """
                {"id":"req_123","model":"gpt-5.4-2026-12-01","choices":[{"message":{"role":"assistant","content":"hello there"}}],
                 "usage":{"prompt_tokens":11,"completion_tokens":3}}
                """, sent);

        Provider p = HttpProviders.openAi("sk-test", base, 2.5, 10.0);
        var model = new Domain.ModelSpec("openai", "gpt-5.4", "2026-12-01");
        var comp = p.complete(model, null, "say hi", new Domain.CallConfig(0.0, 64, 7L, null));

        assertEquals("hello there", comp.text());
        assertEquals("req_123", comp.requestId());
        assertEquals("gpt-5.4-2026-12-01", comp.modelSnapshot());
        assertEquals(11, comp.inputTokens());
        assertEquals(3, comp.outputTokens());
        assertTrue(comp.latencyMs() >= 0);

        assertTrue(sent.get().contains("\"temperature\":0.0"));
        assertTrue(sent.get().contains("\"seed\":7"));
        assertTrue(sent.get().contains("\"model\":\"gpt-5.4\""));
        assertEquals(58L, p.estimateMicroUsd(11, 3)); // 11*2.5 + 3*10 = 57.5 micro-USD, rounded
    }

    @Test
    void anthropicParsesTextBlocks() throws Exception {
        AtomicReference<String> sent = new AtomicReference<>();
        String base = start(200, """
                {"id":"msg_1","model":"claude-opus-5-6-20261221","content":[{"type":"text","text":"hi back"}],
                 "usage":{"input_tokens":9,"output_tokens":2}}
                """, sent);

        Provider p = HttpProviders.anthropic("ak-test", base, 15.0, 75.0);
        var comp = p.complete(new Domain.ModelSpec("anthropic", "claude-opus-5-6", null),
                "be brief", "hello", new Domain.CallConfig(0.0, 32, 7L, null));

        assertEquals("hi back", comp.text());
        assertEquals("msg_1", comp.requestId());
        assertEquals("claude-opus-5-6-20261221", comp.modelSnapshot());
        assertTrue(sent.get().contains("\"system\":\"be brief\""));
        assertTrue(sent.get().contains("\"max_tokens\":32"));
    }

    @Test
    void serverErrorsAreRetryableAndClientErrorsAreNot() throws Exception {
        String base500 = start(500, "{\"error\":\"boom\"}", null);
        Provider p500 = HttpProviders.openAi("k", base500, 0, 0);
        var e500 = assertThrows(ProviderException.class, () -> p500.complete(
                new Domain.ModelSpec("openai", "m", null), null, "x", Domain.CallConfig.deterministic(1)));
        assertTrue(e500.retryable());
        assertEquals(500, e500.status());

        String base400 = start(400, "{\"error\":\"bad request\"}", null);
        Provider p400 = HttpProviders.openAi("k", base400, 0, 0);
        var e400 = assertThrows(ProviderException.class, () -> p400.complete(
                new Domain.ModelSpec("openai", "m", null), null, "x", Domain.CallConfig.deterministic(1)));
        assertFalse(e400.retryable());
        assertEquals(400, e400.status());
    }

    @Test
    void rateLimitIsRetryable() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            int n = hits.incrementAndGet();
            String body = n == 1
                    ? "{\"error\":\"rate limited\"}"
                    : "{\"id\":\"r2\",\"model\":\"m-1\",\"choices\":[{\"message\":{\"content\":\"ok\"}}],\"usage\":{}}";
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(n == 1 ? 429 : 200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();

        Provider p = HttpProviders.openAi("k", "http://127.0.0.1:" + server.getAddress().getPort(), 0, 0);
        Resilience resilience = new Resilience(3, 1, 5, 10, 60_000);
        String text = resilience.call("openai:m", () -> p.complete(
                new Domain.ModelSpec("openai", "m", null), null, "x", Domain.CallConfig.deterministic(1))).text();
        assertEquals("ok", text);
        assertEquals(2, hits.get());
    }
}
