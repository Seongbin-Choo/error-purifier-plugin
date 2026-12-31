package com.errorpurifier.service;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class LlmClientServiceTest {
    private HttpRequest sent;

    private LlmClientService client(String... events) {
        return new LlmClientService(new ConsentAwareHttpSender(() -> true, new ConsentAwareHttpSender.Delegate() {
            public HttpResponse<String> sendString(HttpRequest request) {
                throw new AssertionError();
            }

            public HttpResponse<Stream<String>> sendLines(HttpRequest request) {
                sent = request;
                return new ApiServiceTest.TestResponse<>(request, Stream.of(events).map(event -> "data: " + event));
            }
        }));
    }

    private LlmClientService.LlmResult stream(LlmProvider provider, String... events) throws Exception {
        return client(events).stream(provider, provider.defaultModel(), "fake", "test", AnalysisMode.FAST, text -> {});
    }

    private void expectFailure(LlmProvider provider, String... events) {
        var failure = assertThrows(LlmClientService.AnalysisException.class, () -> stream(provider, events));
        assertEquals(failure.getMessage(), UserMessageFormatter.analysisFailure(failure));
    }

    @Test
    void requiresExplicitSelectionWhenSavedModelHasRetired() {
        var settings = new ErrorPurifierSettings();
        settings.provider = LlmProvider.OPENAI.name();
        for (String id : List.of("gpt-4.1-mini", "custom", "gpt-5-mini")) {
            settings.model = id;
            assertEquals(id, settings.resolvedModel());
        }
        assertThrows(LlmClientService.AnalysisException.class, () -> client().stream(
                settings.selectedProvider(), settings.resolvedModel(), "fake", "test", AnalysisMode.FAST, text -> {}));
        assertNull(sent);
    }

    @Test
    void openAiRequiresCompletionAndEnforcesModeBudget() throws Exception {
        String text = "{\"type\":\"response.output_text.delta\",\"delta\":\"answer\"}";
        for (String type : List.of("response.failed", "response.incomplete", "error")) {
            expectFailure(LlmProvider.OPENAI, text, "{\"type\":\"" + type + "\"}");
        }
        expectFailure(LlmProvider.OPENAI, text);
        String done = "{\"type\":\"response.completed\",\"response\":{\"usage\":{\"total_tokens\":51}}}";
        expectFailure(LlmProvider.OPENAI, done);
        assertEquals(51, stream(LlmProvider.OPENAI, text, done).totalTokens());
        var body = JsonParser.parseString(ApiServiceTest.readBody(sent)).getAsJsonObject();
        assertEquals(1200, body.get("max_output_tokens").getAsInt());
        assertEquals("gpt-6.1-terra", body.get("model").getAsString());
        assertFalse(body.get("store").getAsBoolean());
    }

    @Test
    void geminiRequiresUnblockedAnswerWithStopReason() throws Exception {
        String text = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"answer\"}]}}]}";
        expectFailure(LlmProvider.GEMINI, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        expectFailure(LlmProvider.GEMINI, text);
        expectFailure(LlmProvider.GEMINI, text, "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}");
        expectFailure(LlmProvider.GEMINI, text, "{\"error\":{\"message\":\"denied\"}}");
        assertEquals(18, stream(LlmProvider.GEMINI, text, "{\"candidates\":[{\"finishReason\":\"STOP\"}]}",
                "{\"usageMetadata\":{\"totalTokenCount\":18}}").totalTokens());
    }

    @Test
    void claudeRequiresCompletedTurnAndMessageStop() throws Exception {
        String text = "{\"type\":\"content_block_delta\",\"delta\":{\"text\":\"answer\"}}";
        String end = "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":3}}";
        String stop = "{\"type\":\"message_stop\"}";
        expectFailure(LlmProvider.CLAUDE, text, end);
        expectFailure(LlmProvider.CLAUDE, text, end.replace("end_turn", "max_tokens"), stop);
        expectFailure(LlmProvider.CLAUDE, text, end.replace("end_turn", "refusal"), stop);
        assertEquals(3, stream(LlmProvider.CLAUDE, text, end, stop).outputTokens());
    }
}
