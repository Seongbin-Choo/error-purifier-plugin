package com.errorpurifier.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveDataSanitizerTest {

    private final SensitiveDataSanitizer sanitizer = new SensitiveDataSanitizer();

    @Test
    void preservesNullAndEmptyInput() {
        assertNull(sanitizer.sanitize(null));
        assertEquals("", sanitizer.sanitize(""));
    }

    @Test
    void masksSupportedCredentialFormsAndKeepsDiagnosticContext() {
        String source = """
                java.sql.SQLException: access denied
                Authorization: Bearer bearer-header-secret
                Authorization: Basic dXNlcjpwYXNzd29yZA==
                retry with bearer generic-token.value_1234567890
                aws=AKIA1234567890ABCDEF
                google=AIza123456789012345678901234567890
                openai=sk-123456789012345678901234
                projectKey=sk-proj-123456789012345678901234
                jdbc:mariadb://db/app?user=alice&password=db-secret
                password=plain-password passwd:passwd-value pwd=pwd-value
                api_key=api-value api-key:api-dash-value
                access_token=access-value refresh-token:refresh-value
                client_secret=client-value secret=secret-value
                Caused by: java.net.ConnectException: Connection refused
                """;

        String sanitized = sanitizer.sanitize(source);

        assertTrue(sanitized.contains("java.sql.SQLException: access denied"));
        assertTrue(sanitized.contains("Caused by: java.net.ConnectException: Connection refused"));
        assertTrue(sanitized.contains("Authorization: Bearer [REDACTED]"));
        assertTrue(sanitized.contains("Authorization: Basic [REDACTED]"));
        assertTrue(sanitized.contains("password=[REDACTED]"));
        assertTrue(sanitized.contains("[REDACTED]"));
        for (String secret : new String[]{
                "bearer-header-secret", "dXNlcjpwYXNzd29yZA==", "generic-token.value_1234567890",
                "AKIA1234567890ABCDEF", "AIza123456789012345678901234567890",
                "sk-123456789012345678901234", "sk-proj-123456789012345678901234",
                "alice", "db-secret", "plain-password", "passwd-value", "pwd-value", "api-value",
                "api-dash-value", "access-value", "refresh-value", "client-value", "secret-value"
        }) {
            assertFalse(sanitized.contains(secret), "Secret was not masked: " + secret);
        }
    }

    @Test
    void masksPrivateKeyBlockWithoutRemovingFollowingException() {
        String sanitized = sanitizer.sanitize("""
                -----BEGIN RSA PRIVATE KEY-----
                fake-private-material
                -----END RSA PRIVATE KEY-----
                java.lang.IllegalStateException: failed
                """);

        assertTrue(sanitized.contains("[REDACTED]"));
        assertTrue(sanitized.contains("java.lang.IllegalStateException: failed"));
        assertFalse(sanitized.contains("fake-private-material"));
    }

    @Test
    void masksQuotedAndStructuredCredentials() {
        String source = """
                password="hunter2"
                password: "yaml-secret"
                {"password":"json-secret","Authorization":"Basic dXNlcjpwYXNzL3dvcmQ="}
                Authorization: "Bearer quoted-header-token"
                message="Bearer quoted-generic-token"
                java.lang.IllegalArgumentException: diagnostic context
                """;

        String sanitized = sanitizer.sanitize(source);

        assertTrue(sanitized.contains("password=\"[X]\""));
        assertTrue(sanitized.contains("password: \"[REDACTED]\""));
        assertTrue(sanitized.contains("{\"password\":\"[REDACTED]\",\"Authorization\":\"Basic [REDACTED]\"}"));
        assertTrue(sanitized.contains("Authorization: \"Bearer [REDACTED]\""));
        assertTrue(sanitized.contains("message=\"Bearer [REDACTED]\""));
        assertTrue(sanitized.contains("java.lang.IllegalArgumentException: diagnostic context"));
        for (String secret : new String[]{
                "hunter2", "yaml-secret", "json-secret", "dXNlcjpwYXNzL3dvcmQ=",
                "quoted-header-token", "quoted-generic-token"
        }) {
            assertFalse(sanitized.contains(secret), "Secret was not masked: " + secret);
        }
    }

    @Test
    void masksUnterminatedPrivateKeyFromBeginDelimiterToEndOfInput() {
        String sanitized = sanitizer.sanitize("""
                before key
                -----BEGIN PRIVATE KEY-----
                unterminated-private-material
                """);

        assertEquals("before key\n[REDACTED]", sanitized);
        assertFalse(sanitized.contains("unterminated-private-material"));
    }

    @Test
    void preservesNonSecretJdbcParametersAndGenericDelimiters() {
        String sanitized = sanitizer.sanitize("""
                jdbc:mariadb://db/app?user=alice&password=database-secret&ssl=true&charset=utf8#fragment
                password=generic-secret&ssl=true/path#anchor
                """);

        assertTrue(sanitized.contains("jdbc:mariadb://db/app?user=[X]&password=[REDACTED]&ssl=true&charset=utf8#fragment"));
        assertTrue(sanitized.contains("password=[REDACTED]&ssl=true/path#anchor"));
        assertFalse(sanitized.contains("alice"));
        assertFalse(sanitized.contains("database-secret"));
        assertFalse(sanitized.contains("generic-secret"));
    }

    @Test
    void neverExpandsPayloadWhenSecretsAreShorterThanRedactionMarker() {
        String unit = "password=x ";
        String source = unit.repeat(1_000_000 / unit.length() + 1).substring(0, 1_000_000);

        String sanitized = sanitizer.sanitize(source);

        assertTrue(sanitized.length() <= source.length());
        assertEquals(source.length(), sanitized.length());
        assertFalse(sanitized.contains("password=x"));
    }

    @Test
    void handlesOneMillionCharacterAdversarialPrivateKeyPrefixesInLinearTime() {
        String unit = "-----BEGIN NOT_A_PRIVATE_KEY ";
        String source = unit.repeat(1_000_000 / unit.length() + 1).substring(0, 1_000_000);

        assertTimeout(Duration.ofSeconds(5), () -> {
            String sanitized = sanitizer.sanitize(source);
            assertEquals(source, sanitized);
        });
    }

    @Test
    void sanitizingTwiceIsIdempotent() {
        String once = sanitizer.sanitize("password=secret Authorization: Bearer token");

        assertEquals(once, sanitizer.sanitize(once));
    }

    @Test
    void masksWholeSecretsIncludingEscapesAndSeparators() {
        String input = """
                {"password":"first/second #third &more\\"tail","ok":true}
                secret='ab cd/#ef&gh' password=abc#suffix api_key=abc/def== pwd=abc&def
                password="unterminated with spaces
                java.lang.IllegalStateException: retained
                """;
        String masked = sanitizer.sanitize(input);
        assertEquals("""
                {"password":"[REDACTED]","ok":true}
                secret='[REDACTED]' password=[REDACTED] api_key=[X] pwd=[X]
                password="[REDACTED]
                java.lang.IllegalStateException: retained
                """, masked);
        assertEquals(masked, sanitizer.sanitize(masked));
        assertTrue(masked.length() <= input.length());
    }

    @Test
    void masksPrettyPrintedValuesAndPreservesUnrelatedLines() {
        for (String newline : new String[]{"\n", "\r\n"}) {
            String json = "{\"password\":" + newline + "  \"DEMO_SUFFIX\"}";
            assertEquals("{\"password\":" + newline + "  \"[REDACTED]\"}", sanitizer.sanitize(json));
            assertEquals("password:" + newline + "  '[REDACTED]'",
                    sanitizer.sanitize("password:" + newline + "  'first / next'"));
            String empty = "password:" + newline + "java.lang.IllegalStateException: diagnostic";
            assertEquals(empty, sanitizer.sanitize(empty));
        }
        assertEquals("password=[REDACTED]", sanitizer.sanitize("password=abc}DEMO_SUFFIX"));
        assertEquals("{\"password\":[X]}", sanitizer.sanitize("{\"password\":123}"));
    }
}
