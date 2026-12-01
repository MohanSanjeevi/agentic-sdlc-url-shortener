package com.example.sdlc.llm;

import com.example.sdlc.util.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Anthropic Messages API client using only the JDK HTTP client. */
public final class AnthropicLlmClient implements LlmClient {

    private final String apiKey;
    private final String model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AnthropicLlmClient(String apiKey, String model) {
        this.apiKey = apiKey;
        this.model = model;
    }

    /** Builds a client from ANTHROPIC_API_KEY / SDLC_LLM_MODEL, or {@link LlmClient#NONE} when no key is set. */
    public static LlmClient fromEnv() {
        String key = System.getenv("ANTHROPIC_API_KEY");
        if (key == null || key.isBlank()) return NONE;
        String model = System.getenv().getOrDefault("SDLC_LLM_MODEL", "claude-sonnet-5-5");
        return new AnthropicLlmClient(key, model);
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String describe() {
        return "anthropic:" + model;
    }

    @Override
    public String complete(String system, String user, int maxTokens) throws LlmUnavailableException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("system", system);
        body.put("messages", List.of(Map.of("role", "user", "content", user)));
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/messages"))
                .timeout(Duration.ofSeconds(120))
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 429 || res.statusCode() >= 500) {
                throw new LlmUnavailableException("LLM provider returned " + res.statusCode());
            }
            if (res.statusCode() != 200) {
                throw new LlmUnavailableException("LLM request rejected: " + res.statusCode() + " " + res.body());
            }
            StringBuilder text = new StringBuilder();
            for (Object block : Json.list(Json.parseObject(res.body()).get("content"))) {
                Map<String, Object> b = Json.map(block);
                if ("text".equals(b.get("type"))) text.append(b.get("text"));
            }
            return text.toString();
        } catch (IOException e) {
            throw new LlmUnavailableException("LLM call failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("Interrupted", e);
        }
    }
}
