package io.driftwatch;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal HTTP clients for OpenAI-compatible and Anthropic chat APIs.
 *
 * <p>These deliberately do one thing each: one request, one response, accurate status
 * classification. Retries, breakers and budgets are layered on top in {@link Resilience}
 * and {@link BudgetGuard} so all providers behave identically.
 */
public final class HttpProviders {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);

    private HttpProviders() {}

    public static Provider openAi(String apiKey, String baseUrl, double inPerMTok, double outPerMTok) {
        return new OpenAi(apiKey, normalize(baseUrl, "https://api.openai.com/v1"), inPerMTok, outPerMTok);
    }

    public static Provider anthropic(String apiKey, String baseUrl, double inPerMTok, double outPerMTok) {
        return new Anthropic(apiKey, normalize(baseUrl, "https://api.anthropic.com"), inPerMTok, outPerMTok);
    }

    private static String normalize(String baseUrl, String fallback) {
        String u = (baseUrl == null || baseUrl.isBlank()) ? fallback : baseUrl;
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    static long costMicroUsd(int inTokens, int outTokens, double inPerMTok, double outPerMTok) {
        double usd = inTokens / 1_000_000.0 * inPerMTok + outTokens / 1_000_000.0 * outPerMTok;
        return Math.round(usd * 1_000_000.0);
    }

    // ------------------------------------------------------------ OpenAI-compatible

    private static final class OpenAi implements Provider {
        private final String apiKey;
        private final String baseUrl;
        private final double inPerMTok;
        private final double outPerMTok;

        OpenAi(String apiKey, String baseUrl, double inPerMTok, double outPerMTok) {
            this.apiKey = apiKey;
            this.baseUrl = baseUrl;
            this.inPerMTok = inPerMTok;
            this.outPerMTok = outPerMTok;
        }

        @Override
        public String name() {
            return "openai";
        }

        @Override
        public Domain.Completion complete(Domain.ModelSpec model, String system, String user,
                                          Domain.CallConfig cfg) throws ProviderException {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model.model());
            List<Map<String, String>> messages = new ArrayList<>();
            if (system != null && !system.isBlank()) {
                messages.add(Map.of("role", "system", "content", system));
            }
            messages.add(Map.of("role", "user", "content", user));
            body.put("messages", messages);
            body.put("temperature", cfg.temperature());
            body.put("max_tokens", cfg.maxTokens());
            if (cfg.temperature() == 0.0) body.put("seed", cfg.seed());

            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Authorization", "Bearer " + apiKey);
            headers.put("Content-Type", "application/json");
            HttpResult res = post(baseUrl + "/chat/completions", headers, body);
            JsonNode root = res.node();

            JsonNode choice = root.path("choices").path(0).path("message");
            String text = choice.path("content").isTextual() ? choice.path("content").asText() : "";
            int in = root.path("usage").path("prompt_tokens").asInt(Runner.estimateTokens(system) + Runner.estimateTokens(user));
            int out = root.path("usage").path("completion_tokens").asInt(Runner.estimateTokens(text));
            String snapshot = root.path("model").isTextual()
                    ? root.path("model").asText()
                    : (model.snapshot() != null ? model.snapshot() : model.model());
            return new Domain.Completion(text, root.path("id").asText(""), snapshot, in, out, res.latencyMs());
        }

        @Override
        public long estimateMicroUsd(int inputTokens, int outputTokens) {
            return costMicroUsd(inputTokens, outputTokens, inPerMTok, outPerMTok);
        }
    }

    // ---------------------------------------------------------------------- Anthropic

    private static final class Anthropic implements Provider {
        private final String apiKey;
        private final String baseUrl;
        private final double inPerMTok;
        private final double outPerMTok;

        Anthropic(String apiKey, String baseUrl, double inPerMTok, double outPerMTok) {
            this.apiKey = apiKey;
            this.baseUrl = baseUrl;
            this.inPerMTok = inPerMTok;
            this.outPerMTok = outPerMTok;
        }

        @Override
        public String name() {
            return "anthropic";
        }

        @Override
        public Domain.Completion complete(Domain.ModelSpec model, String system, String user,
                                          Domain.CallConfig cfg) throws ProviderException {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model.model());
            body.put("max_tokens", cfg.maxTokens());
            body.put("temperature", cfg.temperature());
            if (system != null && !system.isBlank()) body.put("system", system);
            body.put("messages", List.of(Map.of("role", "user", "content", user)));

            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("x-api-key", apiKey);
            headers.put("anthropic-version", "2023-06-01");
            headers.put("Content-Type", "application/json");
            HttpResult res = post(baseUrl + "/v1/messages", headers, body);
            JsonNode root = res.node();

            StringBuilder text = new StringBuilder();
            for (JsonNode block : root.path("content")) {
                if ("text".equals(block.path("type").asText())) text.append(block.path("text").asText());
            }
            int in = root.path("usage").path("input_tokens").asInt(Runner.estimateTokens(system) + Runner.estimateTokens(user));
            int out = root.path("usage").path("output_tokens").asInt(Runner.estimateTokens(text.toString()));
            String snapshot = root.path("model").isTextual()
                    ? root.path("model").asText()
                    : (model.snapshot() != null ? model.snapshot() : model.model());
            return new Domain.Completion(text.toString(), root.path("id").asText(""), snapshot, in, out, res.latencyMs());
        }

        @Override
        public long estimateMicroUsd(int inputTokens, int outputTokens) {
            return costMicroUsd(inputTokens, outputTokens, inPerMTok, outPerMTok);
        }
    }

    // ------------------------------------------------------------------------- HTTP

    private static HttpResult post(String url, Map<String, String> headers, Map<String, Object> body)
            throws ProviderException {
        String payload;
        try {
            payload = Json.MAPPER.writeValueAsString(body);
        } catch (IOException e) {
            throw new ProviderException("could not serialize request", false, e);
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        headers.forEach(builder::header);

        long started = System.nanoTime();
        HttpResponse<String> response;
        try {
            response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new ProviderException("request timed out after " + REQUEST_TIMEOUT.toSeconds() + "s", true, e);
        } catch (IOException e) {
            throw new ProviderException("network error: " + e.getMessage(), true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException("interrupted", false, e);
        }
        long latencyMs = (System.nanoTime() - started) / 1_000_000;

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderException(
                    "HTTP " + response.statusCode() + ": " + snippet(response.body()),
                    ProviderException.isRetryableStatus(response.statusCode()),
                    response.statusCode(), null);
        }

        JsonNode root;
        try {
            root = Json.MAPPER.readTree(response.body());
        } catch (IOException e) {
            throw new ProviderException("provider returned non-JSON body: " + snippet(response.body()), true, e);
        }
        if (root == null || root.isMissingNode()) {
            throw new ProviderException("provider returned empty body", true);
        }
        return new HttpResult(root, latencyMs);
    }

    record HttpResult(JsonNode node, long latencyMs) {}

    private static String snippet(String body) {
        if (body == null) return "";
        String t = body.replaceAll("\\s+", " ").strip();
        return t.length() <= 400 ? t : t.substring(0, 400) + "...";
    }
}
