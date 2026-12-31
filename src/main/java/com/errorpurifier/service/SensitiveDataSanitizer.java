package com.errorpurifier.service;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Best-effort client-side protection applied before console logs leave the IDE.
 * The backend repeats these checks as a second line of defense.
 */
public final class SensitiveDataSanitizer {

    private static final String REDACTED = "[REDACTED]";
    private static final String SHORT_REDACTED = "[X]";
    private static final String PRIVATE_KEY_BEGIN = "-----BEGIN ";
    private static final String PRIVATE_KEY_TYPE_END = "PRIVATE KEY-----";
    private static final int MAX_PRIVATE_KEY_LABEL_CHARACTERS = 64;

    private static final Pattern JDBC_URL = Pattern.compile("(?i)jdbc:[^\\s\\\"']+");
    private static final Rule JDBC_CREDENTIAL = new Rule(Pattern.compile(
            "(?i)([?&](?:user|username|password)=)([^&#\\s\\\"']+)"
    ), 2);

    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)\\b(?:password|passwd|pwd|api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret)\\b([\"']?)\\h*([:=])\\h*"
    );
    private static final Pattern QUERY_PARAMETER = Pattern.compile("&[A-Za-z_][A-Za-z0-9_.-]*=");

    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile(
                    "(?i)([\"']?authorization[\"']?\\s*:\\s*[\\\"']?(?:bearer|basic)\\s+)([^\\s,;\\\"'}]+)([\\\"']?)"
            ), 2),
            new Rule(Pattern.compile(
                    "(?i)(\\bbearer\\s+[\\\"']?)([A-Za-z0-9._~+\\-/]+=*)([\\\"']?)"
            ), 2),
            new Rule(Pattern.compile("\\b(AKIA[0-9A-Z]{16})\\b"), 1),
            new Rule(Pattern.compile("\\b(AIza[0-9A-Za-z_\\-]{20,})\\b"), 1),
            new Rule(Pattern.compile("\\b(sk-(?:proj-)?[A-Za-z0-9_\\-]{20,})\\b"), 1)
    );

    public String sanitize(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String sanitized = maskPrivateKeys(input);
        sanitized = maskJdbcCredentials(sanitized);
        for (Rule rule : RULES) {
            sanitized = apply(rule, sanitized);
        }
        return maskAssignments(sanitized);
    }

    private String maskAssignments(String input) {
        Matcher keys = ASSIGNMENT.matcher(input);
        Matcher parameter = QUERY_PARAMETER.matcher(input);
        StringBuilder output = new StringBuilder(input.length());
        int cursor = 0;
        while (keys.find(cursor)) {
            int start = keys.end();
            if (start == input.length()) break;
            boolean colon = keys.group(2).equals(":");
            boolean structuredKey = colon && !keys.group(1).isEmpty();
            if (colon && (input.charAt(start) == '\n' || input.charAt(start) == '\r')) {
                // A pretty-printed value can start on the next line. Never consume an
                // unrelated diagnostic after an empty assignment.
                int next = start;
                while (next < input.length() && Character.isWhitespace(input.charAt(next))) next++;
                if (next < input.length() && (input.charAt(next) == '"' || input.charAt(next) == '\'')) {
                    start = next;
                }
            }
            char quote = input.charAt(start);
            boolean quoted = quote == '"' || quote == '\'';
            if (quoted) start++;
            int end = start;
            boolean escaped = false;
            while (end < input.length()) {
                char ch = input.charAt(end);
                if (ch == '\n' || ch == '\r') break;
                if (quoted) {
                    if (!escaped && ch == quote) break;
                    escaped = !escaped && ch == '\\';
                } else if (Character.isWhitespace(ch) || ",;\"'".indexOf(ch) >= 0
                        || (structuredKey && ch == '}')
                        || (ch == '&' && parameter.region(end, input.length()).lookingAt())) {
                    break;
                }
                end++;
            }
            output.append(input, cursor, start).append(redactionMarker(end - start));
            cursor = end;
        }
        return output.append(input, cursor, input.length()).toString();
    }

    private String maskPrivateKeys(String input) {
        StringBuilder sanitized = new StringBuilder(input.length());
        int copyFrom = 0;
        int searchFrom = 0;
        while (searchFrom < input.length()) {
            int begin = findLiteral(input, PRIVATE_KEY_BEGIN, searchFrom);
            if (begin < 0) {
                break;
            }
            BeginDelimiter delimiter = parseBeginDelimiter(input, begin);
            if (delimiter == null) {
                searchFrom = begin + PRIVATE_KEY_BEGIN.length();
                continue;
            }

            String endDelimiter = "-----END " + delimiter.label() + PRIVATE_KEY_TYPE_END;
            int endStart = findLiteral(input, endDelimiter, delimiter.endExclusive());
            int blockEnd = endStart < 0 ? input.length() : endStart + endDelimiter.length();
            sanitized.append(input, copyFrom, begin);
            sanitized.append(redactionMarker(blockEnd - begin));
            copyFrom = blockEnd;
            if (endStart < 0) {
                return sanitized.toString();
            }
            searchFrom = blockEnd;
        }
        sanitized.append(input, copyFrom, input.length());
        return sanitized.toString();
    }

    private BeginDelimiter parseBeginDelimiter(String input, int begin) {
        int labelStart = begin + PRIVATE_KEY_BEGIN.length();
        int maxSuffixStart = Math.min(
                input.length() - PRIVATE_KEY_TYPE_END.length(),
                labelStart + MAX_PRIVATE_KEY_LABEL_CHARACTERS
        );
        for (int index = labelStart; index <= maxSuffixStart; index++) {
            if (input.regionMatches(index, PRIVATE_KEY_TYPE_END, 0, PRIVATE_KEY_TYPE_END.length())) {
                String label = input.substring(labelStart, index);
                if (label.isEmpty() || label.endsWith(" ")) {
                    return new BeginDelimiter(label, index + PRIVATE_KEY_TYPE_END.length());
                }
                return null;
            }
            char current = input.charAt(index);
            if (current != ' ' && (current < 'A' || current > 'Z')) {
                return null;
            }
        }
        return null;
    }

    private int findLiteral(String input, String target, int fromIndex) {
        int lastStart = input.length() - target.length();
        for (int index = Math.max(0, fromIndex); index <= lastStart; index++) {
            if (input.regionMatches(index, target, 0, target.length())) {
                return index;
            }
        }
        return -1;
    }

    private String maskJdbcCredentials(String input) {
        Matcher jdbcUrlMatcher = JDBC_URL.matcher(input);
        StringBuilder sanitized = new StringBuilder(input.length());
        while (jdbcUrlMatcher.find()) {
            String jdbcUrl = apply(JDBC_CREDENTIAL, jdbcUrlMatcher.group());
            jdbcUrlMatcher.appendReplacement(sanitized, Matcher.quoteReplacement(jdbcUrl));
        }
        jdbcUrlMatcher.appendTail(sanitized);
        return sanitized.toString();
    }

    private String apply(Rule rule, String input) {
        Matcher matcher = rule.pattern().matcher(input);
        StringBuilder sanitized = new StringBuilder(input.length());
        while (matcher.find()) {
            int secretStart = matcher.start(rule.secretGroup()) - matcher.start();
            int secretEnd = matcher.end(rule.secretGroup()) - matcher.start();
            String match = matcher.group();
            String replacement = match.substring(0, secretStart)
                    + redactionMarker(secretEnd - secretStart)
                    + match.substring(secretEnd);
            matcher.appendReplacement(sanitized, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sanitized);
        return sanitized.toString();
    }

    private String redactionMarker(int availableCharacters) {
        if (availableCharacters >= REDACTED.length()) {
            return REDACTED;
        }
        if (availableCharacters >= SHORT_REDACTED.length()) {
            return SHORT_REDACTED;
        }
        return "*".repeat(Math.max(0, availableCharacters));
    }

    private record Rule(Pattern pattern, int secretGroup) {
    }

    private record BeginDelimiter(String label, int endExclusive) {
    }
}
