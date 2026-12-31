package com.errorpurifier.service;

import com.errorpurifier.ErrorPurifierBundle;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class LlmClientService {
    private final ConsentAwareHttpSender httpSender;

    public LlmClientService() {
        this(ConsentAwareHttpSender.using(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()));
    }

    LlmClientService(ConsentAwareHttpSender httpSender) {
        this.httpSender = httpSender;
    }

    public LlmResult stream(LlmProvider provider, String model, String apiKey, String prompt, AnalysisMode analysisMode, Consumer<String> onDelta) throws Exception {
        if (provider.isRetired(model)) throw new AnalysisException("llm.error.retired");
        long startedAt = System.nanoTime();
        Usage usage = switch (provider) {
            case OPENAI -> streamOpenAi(model, apiKey, prompt, analysisMode, onDelta);
            case GEMINI -> streamGemini(model, apiKey, prompt, analysisMode, onDelta);
            case CLAUDE -> streamClaude(model, apiKey, prompt, analysisMode, onDelta);
        };
        return new LlmResult(usage.inputTokens, usage.outputTokens, usage.thinkingTokens, usage.totalTokens,
                (System.nanoTime() - startedAt) / 1_000_000);
    }

    public void verifyConnection(LlmProvider provider, String model, String apiKey) throws Exception {
        if (provider.isRetired(model)) throw new AnalysisException("llm.error.retired");
        HttpRequest request = switch (provider) {
            case OPENAI -> HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/models/" + encodePathSegment(model)))
                    .header("Authorization", "Bearer " + apiKey)
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build();
            case GEMINI -> HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + encodePathSegment(model)))
                    .header("x-goog-api-key", apiKey)
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build();
            case CLAUDE -> HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/models/" + encodePathSegment(model)))
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build();
        };
        HttpResponse<String> response = httpSender.sendString(request);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(ErrorPurifierBundle.message("llm.error.connection", response.statusCode(),
                    extractErrorMessage(response.body())));
        }
    }

    private Usage streamOpenAi(String model, String apiKey, String prompt, AnalysisMode analysisMode, Consumer<String> onDelta) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("input", prompt);
        body.addProperty("stream", true);
        body.addProperty("store", false);
        body.addProperty("max_output_tokens", analysisMode.maxOutputTokens());
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/responses"))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return consumeSse(request, LlmProvider.OPENAI, onDelta, (event, emit) -> {
            if ("response.output_text.delta".equals(type(event))) {
                emit.accept(event.get("delta").getAsString());
            }
            if ("response.completed".equals(type(event))) {
                JsonObject usage = event.getAsJsonObject("response").getAsJsonObject("usage");
                int thinkingTokens = usage != null && usage.has("output_tokens_details")
                        ? number(usage.getAsJsonObject("output_tokens_details"), "reasoning_tokens") : 0;
                return usage == null ? null : new Usage(number(usage, "input_tokens"), number(usage, "output_tokens"), thinkingTokens, number(usage, "total_tokens"));
            }
            return null;
        });
    }

    private Usage streamGemini(String model, String apiKey, String prompt, AnalysisMode analysisMode, Consumer<String> onDelta) throws Exception {
        JsonObject part = new JsonObject();
        part.addProperty("text", prompt);
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject content = new JsonObject();
        content.add("parts", parts);
        JsonArray contents = new JsonArray();
        contents.add(content);
        JsonObject body = new JsonObject();
        body.add("contents", contents);
        JsonObject generationConfig = new JsonObject();
        generationConfig.addProperty("maxOutputTokens", analysisMode.maxOutputTokens());
        JsonObject thinkingConfig = new JsonObject();
        if (model.startsWith("gemini-3")) {
            thinkingConfig.addProperty("thinkingLevel", analysisMode.geminiThinkingLevel());
        } else if (model.startsWith("gemini-2.5")) {
            thinkingConfig.addProperty("thinkingBudget", analysisMode.geminiThinkingBudget());
        }
        if (!thinkingConfig.entrySet().isEmpty()) {
            generationConfig.add("thinkingConfig", thinkingConfig);
        }
        body.add("generationConfig", generationConfig);
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + URLEncoder.encode(model, StandardCharsets.UTF_8)
                + ":streamGenerateContent?alt=sse";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return consumeSse(request, LlmProvider.GEMINI, onDelta, (event, emit) -> {
            if (event.has("candidates") && !event.getAsJsonArray("candidates").isEmpty()) {
                JsonObject candidate = event.getAsJsonArray("candidates").get(0).getAsJsonObject();
                if (candidate.has("content") && candidate.getAsJsonObject("content").has("parts")) {
                    for (var element : candidate.getAsJsonObject("content").getAsJsonArray("parts")) {
                        JsonObject responsePart = element.getAsJsonObject();
                        if (responsePart.has("text")) emit.accept(responsePart.get("text").getAsString());
                    }
                }
            }
            if (event.has("usageMetadata")) {
                JsonObject usage = event.getAsJsonObject("usageMetadata");
                return new Usage(number(usage, "promptTokenCount"), number(usage, "candidatesTokenCount"),
                        number(usage, "thoughtsTokenCount"), number(usage, "totalTokenCount"));
            }
            return null;
        });
    }

    private Usage streamClaude(String model, String apiKey, String prompt, AnalysisMode analysisMode, Consumer<String> onDelta) throws Exception {
        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        message.addProperty("content", prompt);
        JsonArray messages = new JsonArray();
        messages.add(message);
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("max_tokens", analysisMode.maxOutputTokens());
        body.addProperty("stream", true);
        body.add("messages", messages);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/messages"))
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        final int[] inputTokens = {0};
        return consumeSse(request, LlmProvider.CLAUDE, onDelta, (event, emit) -> {
            if ("message_start".equals(type(event))) {
                inputTokens[0] = number(event.getAsJsonObject("message").getAsJsonObject("usage"), "input_tokens");
            }
            if ("content_block_delta".equals(type(event)) && event.getAsJsonObject("delta").has("text")) {
                emit.accept(event.getAsJsonObject("delta").get("text").getAsString());
            }
            if ("message_delta".equals(type(event))) {
                int outputTokens = number(event.getAsJsonObject("usage"), "output_tokens");
                return new Usage(inputTokens[0], outputTokens, 0, inputTokens[0] + outputTokens);
            }
            return null;
        });
    }

    private Usage consumeSse(HttpRequest request, LlmProvider provider, Consumer<String> onDelta,
                             EventConsumer eventConsumer) throws Exception {
        HttpResponse<Stream<String>> response = httpSender.sendLines(request);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            try (Stream<String> lines = response.body()) {
                String body = lines.limit(20).collect(java.util.stream.Collectors.joining("\n"));
                throw new IOException(ErrorPurifierBundle.message("llm.error.request", response.statusCode(),
                        body.isBlank() ? ErrorPurifierBundle.message("llm.error.emptyBody") : extractErrorMessage(body)));
            }
        }
        Usage latestUsage = new Usage(0, 0, 0, 0);
        StreamStatus status = new StreamStatus();
        try (Stream<String> lines = response.body()) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]") || data.isEmpty()) continue;
                JsonObject event = JsonParser.parseString(data).getAsJsonObject();
                status.check(provider, event);
                Usage usage = eventConsumer.accept(event, delta -> {
                    if (!delta.isBlank()) status.hasText = true;
                    onDelta.accept(delta);
                });
                if (usage != null) latestUsage = usage;
            }
        } catch (UncheckedIOException | com.google.gson.JsonParseException | IllegalStateException e) {
            throw new AnalysisException("llm.error.incomplete");
        }
        if (!status.completed || !status.hasText) throw new AnalysisException("llm.error.incomplete");
        return latestUsage;
    }

    private String type(JsonObject event) { return event.has("type") ? event.get("type").getAsString() : ""; }
    private int number(JsonObject value, String key) { return value != null && value.has(key) ? value.get(key).getAsInt() : 0; }

    private String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String extractErrorMessage(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            if (root.has("error") && root.get("error").isJsonObject()) {
                JsonObject error = root.getAsJsonObject("error");
                if (error.has("message")) return error.get("message").getAsString();
            }
        } catch (RuntimeException ignored) { }
        return body.length() <= 1_000 ? body : body.substring(0, 1_000) + "…";
    }

    static final class AnalysisException extends IOException {
        AnalysisException(@org.jetbrains.annotations.PropertyKey(resourceBundle = ErrorPurifierBundle.BUNDLE) String key) {
            super(ErrorPurifierBundle.message(key));
        }
    }

    private final class StreamStatus {
        private boolean completed;
        private boolean claudeStopped;
        private boolean hasText;

        private void check(LlmProvider provider, JsonObject event) throws AnalysisException {
            String type = type(event);
            if ("error".equals(type) || (event.has("error") && !event.get("error").isJsonNull())) {
                throw new AnalysisException("llm.error.streamFailed");
            }
            switch (provider) {
                case OPENAI -> {
                    if ("response.failed".equals(type)) throw new AnalysisException("llm.error.streamFailed");
                    if ("response.incomplete".equals(type)) throw new AnalysisException("llm.error.incomplete");
                    if ("response.completed".equals(type)) {
                        JsonObject response = event.getAsJsonObject("response");
                        if (response == null || (response.has("status") && !"completed".equals(response.get("status").getAsString()))) {
                            throw new AnalysisException("llm.error.incomplete");
                        }
                        completed = true;
                    }
                }
                case GEMINI -> {
                    if (event.has("promptFeedback") && event.getAsJsonObject("promptFeedback").has("blockReason")) {
                        throw new AnalysisException("llm.error.blocked");
                    }
                    if (event.has("candidates") && !event.getAsJsonArray("candidates").isEmpty()) {
                        JsonObject candidate = event.getAsJsonArray("candidates").get(0).getAsJsonObject();
                        if (candidate.has("finishReason")) {
                            String reason = candidate.get("finishReason").getAsString();
                            if ("MAX_TOKENS".equals(reason)) throw new AnalysisException("llm.error.incomplete");
                            if (!"STOP".equals(reason)) throw new AnalysisException("llm.error.blocked");
                            completed = true;
                        }
                    }
                }
                case CLAUDE -> {
                    if ("message_delta".equals(type)) {
                        JsonObject delta = event.getAsJsonObject("delta");
                        if (delta != null && delta.has("stop_reason") && !delta.get("stop_reason").isJsonNull()) {
                            String reason = delta.get("stop_reason").getAsString();
                            if ("refusal".equals(reason)) throw new AnalysisException("llm.error.blocked");
                            if (!"end_turn".equals(reason) && !"stop_sequence".equals(reason)) {
                                throw new AnalysisException("llm.error.incomplete");
                            }
                            claudeStopped = true;
                        }
                    }
                    if ("message_stop".equals(type)) completed = claudeStopped;
                }
            }
        }
    }

    private interface EventConsumer { Usage accept(JsonObject event, Consumer<String> emit); }
    private record Usage(int inputTokens, int outputTokens, int thinkingTokens, int totalTokens) { }
    public record LlmResult(int inputTokens, int outputTokens, int thinkingTokens, int totalTokens, long latencyMs) { }
}
