package com.errorpurifier.service;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLSession;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiServiceTest {

    @Test
    void masksChosenLogBeforeBuildingNetworkBodyAndDoesNotDuplicateSelection() {
        String secret = "sk-proj-123456789012345678901234";
        String selectedLog = "java.lang.IllegalStateException password=hidden " + secret;
        ApiService service = new ApiService(null, new SensitiveDataSanitizer());

        ApiService.PreparePayload payload = service.preparePayload("ignored full log", selectedLog);
        JsonObject body = ApiService.buildPrepareRequestBody(payload, Map.of(), Map.of("ide", "intellij"));
        String serializedBody = body.toString();

        assertEquals(selectedLog.length(), payload.originalCharacters());
        assertEquals("java.lang.IllegalStateException password=[X] [REDACTED]",
                body.get("rawLog").getAsString());
        assertTrue(body.get("selectedText").isJsonNull());
        assertTrue(serializedBody.contains("[REDACTED]"));
        assertFalse(serializedBody.contains("hidden"));
        assertFalse(serializedBody.contains(secret));
        assertFalse(serializedBody.contains("ignored full log"));
    }

    @Test
    void actualHttpBoundaryReceivesOnlySanitizedSinglePayload() throws Exception {
        String secret = "sk-proj-actual-boundary-secret-1234567890";
        String selectedLog = "Authorization: Bearer " + secret;
        AtomicReference<HttpRequest> capturedRequest = new AtomicReference<>();
        ConsentAwareHttpSender sender = new ConsentAwareHttpSender(() -> true, new ConsentAwareHttpSender.Delegate() {
            @Override
            public HttpResponse<String> sendString(HttpRequest request) {
                capturedRequest.set(request);
                return new TestResponse<>(request, unreadyResponse().toString());
            }

            @Override
            public HttpResponse<Stream<String>> sendLines(HttpRequest request) {
                throw new AssertionError("Streaming transport is not used for backend prompt preparation");
            }
        });
        ApiService service = new ApiService(sender, new SensitiveDataSanitizer(),
                () -> "http://localhost:8080/api/v1");
        ApiService.PreparePayload payload = service.preparePayload("ignored full log", selectedLog);

        service.sendPrepareRequest(payload, Map.of(), Map.of("ide", "intellij"), "device-id");

        HttpRequest request = capturedRequest.get();
        String requestBody = readBody(request);
        JsonObject json = com.google.gson.JsonParser.parseString(requestBody).getAsJsonObject();
        assertEquals("/api/v1/prompt/prepare", request.uri().getPath());
        assertEquals("device-id", request.headers().firstValue("X-Device-UUID").orElseThrow());
        assertEquals("Authorization: Bearer [REDACTED]", json.get("rawLog").getAsString());
        assertTrue(json.get("selectedText").isJsonNull());
        assertTrue(requestBody.contains("[REDACTED]"));
        assertFalse(requestBody.contains(secret));
        assertFalse(requestBody.contains("ignored full log"));
    }

    @Test
    void masksFullLogWhenThereIsNoSelection() {
        ApiService service = new ApiService(null, new SensitiveDataSanitizer());

        ApiService.PreparePayload payload = service.preparePayload("ERROR password=full-secret", null);

        assertEquals("ERROR password=[REDACTED]", payload.sanitizedLog());
        assertEquals("ERROR password=full-secret".length(), payload.originalCharacters());
    }

    @Test
    void preservesPreMaskingCharacterCountInPreparedPrompt() {
        JsonObject response = unreadyResponse();
        response.addProperty("originalCharacters", 31);

        ApiService.PreparedPrompt prompt = ApiService.parsePreparedPrompt(response, 73);

        assertEquals(73, prompt.originalCharacters());
    }

    @Test
    void parsesKnownGuidanceCodeAndUsesEnglishBundleByDefault() {
        JsonObject response = unreadyResponse();
        response.addProperty("guidanceCode", "BUILD_WRAPPER_ONLY");
        response.addProperty("guidance", "legacy Korean guidance");

        ApiService.PreparedPrompt prompt = ApiService.parsePreparedPrompt(response);

        assertEquals("BUILD_WRAPPER_ONLY", prompt.guidanceCode());
        assertEquals("guidance.buildWrapperOnly", prompt.guidanceMessageKey());
        assertTrue(prompt.localizedGuidance().startsWith("The console contains only a Gradle"));
    }

    @Test
    void missingOrUnknownGuidanceCodeFallsBackToLegacyGuidance() {
        JsonObject missingCode = unreadyResponse();
        missingCode.addProperty("guidance", "legacy missing-code guidance");
        ApiService.PreparedPrompt missingPrompt = ApiService.parsePreparedPrompt(missingCode);

        JsonObject unknownCode = unreadyResponse();
        unknownCode.addProperty("guidanceCode", "FUTURE_SERVER_CODE");
        unknownCode.addProperty("guidance", "future fallback guidance");
        ApiService.PreparedPrompt unknownPrompt = ApiService.parsePreparedPrompt(unknownCode);

        assertNull(missingPrompt.guidanceMessageKey());
        assertEquals("legacy missing-code guidance", missingPrompt.localizedGuidance());
        assertNull(unknownPrompt.guidanceMessageKey());
        assertEquals("future fallback guidance", unknownPrompt.localizedGuidance());
    }

    @Test
    void healthCheckHonorsConsentAndUsesOnlyTheEnteredBackendUrl() throws Exception {
        var granted = new java.util.concurrent.atomic.AtomicBoolean(false);
        var captured = new AtomicReference<HttpRequest>();
        var status = new AtomicReference<>("UP");
        var sender = new ConsentAwareHttpSender(granted::get, new ConsentAwareHttpSender.Delegate() {
            public HttpResponse<String> sendString(HttpRequest request) {
                captured.set(request);
                return new TestResponse<>(request, "{\"status\":\"" + status.get() + "\"}");
            }

            public HttpResponse<Stream<String>> sendLines(HttpRequest request) {
                throw new AssertionError();
            }
        });
        ApiService service = new ApiService(sender);
        String url = "http://localhost:8081/demo/";
        assertThrows(ConsentAwareHttpSender.ConsentRequiredException.class, () -> service.verifyBackend(url));
        assertNull(captured.get());
        granted.set(true);
        assertThrows(IllegalArgumentException.class, () -> service.verifyBackend("http://user:pass@localhost"));
        assertNull(captured.get());
        service.verifyBackend(url);
        assertEquals("http://localhost:8081/demo/api/v1/health", captured.get().uri().toString());
        assertEquals("GET", captured.get().method());
        assertTrue(captured.get().bodyPublisher().isEmpty());
        assertTrue(captured.get().headers().map().isEmpty());
        status.set("DOWN");
        assertThrows(java.io.IOException.class, () -> service.verifyBackend(url));
    }

    static String readBody(HttpRequest request) {
        HttpRequest.BodyPublisher publisher = request.bodyPublisher().orElseThrow();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CompletableFuture<String> completed = new CompletableFuture<>();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                output.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                completed.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                completed.complete(output.toString(StandardCharsets.UTF_8));
            }
        });
        return completed.join();
    }

    private static JsonObject unreadyResponse() {
        JsonObject response = new JsonObject();
        response.addProperty("cacheHit", false);
        response.addProperty("cacheKey", "a".repeat(64));
        response.addProperty("exceptionType", "UNKNOWN");
        response.addProperty("preparedPrompt", "");
        response.addProperty("refinedLog", "BUILD FAILED");
        response.addProperty("originalCharacters", 12);
        response.addProperty("refinedCharacters", 12);
        response.addProperty("preparedCharacters", 12);
        response.addProperty("analysisReady", false);
        return response;
    }

    record TestResponse<T>(HttpRequest request, T body) implements HttpResponse<T> {
        @Override
        public int statusCode() {
            return 200;
        }

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (name, value) -> true);
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
