package com.errorpurifier.service;

import com.intellij.openapi.project.Project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class ProjectContextCollector {

    private static final List<String> CANDIDATES = List.of(
            "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "pom.xml",
            "src/main/resources/application.yml", "src/main/resources/application.yaml", "src/main/resources/application.properties"
    );
    private static final Pattern GROUP = Pattern.compile(
            "(?m)^\\h*group\\h*=\\h*['\"]([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)['\"]\\h*$");
    private static final Pattern JAVA_VERSION = Pattern.compile(
            "(?i)(?:sourceCompatibility\\h*=\\h*['\"]?|JavaLanguageVersion\\.of\\(|JavaVersion\\.VERSION_|<java\\.version>)([0-9]{1,2})\\b");
    private static final Pattern LOMBOK = Pattern.compile("(?i)\\blombok\\b");

    private ProjectContextCollector() {
    }

    public static Map<String, String> collectProjectFiles(Project project) {
        Map<String, String> files = new LinkedHashMap<>();
        String basePath = project.getBasePath();
        if (basePath == null) {
            return files;
        }
        Path root = Path.of(basePath);
        for (String relativePath : CANDIDATES) {
            Path candidate = root.resolve(relativePath);
            if (!Files.isRegularFile(candidate)) {
                continue;
            }
            files.put(relativePath, safeMetadata(candidate, relativePath));
        }
        return files;
    }

    public static Map<String, String> environmentTags() {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("ide", "intellij");
        tags.put("plugin", "error-purifier");
        return tags;
    }

    private static String safeMetadata(Path path, String relativePath) {
        try {
            String lowerPath = relativePath.toLowerCase(Locale.ROOT);
            if (lowerPath.endsWith(".yml") || lowerPath.endsWith(".yaml") || lowerPath.endsWith(".properties")) {
                return "spring configuration file present";
            }
            if (Files.size(path) > 512 * 1024) return "metadata unavailable";
            return buildMetadata(Files.readString(path));
        } catch (IOException exception) {
            return "metadata unavailable";
        }
    }

    // Reconstruct only the markers understood by the backend, never a whole build-file line.
    static String buildMetadata(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder();
        if (lower.contains("org.springframework.boot") || lower.contains("spring-boot")) {
            result.append("org.springframework.boot:\n");
        }
        if (lower.contains("org.jetbrains.kotlin") || lower.contains("kotlin(")) {
            result.append("org.jetbrains.kotlin\n");
        }
        if (LOMBOK.matcher(content).find()) result.append("lombok\n");
        var version = JAVA_VERSION.matcher(content);
        if (version.find()) result.append("sourceCompatibility=").append(version.group(1)).append('\n');
        var group = GROUP.matcher(content);
        if (group.find() && group.group(1).length() <= 255) {
            result.append("group='").append(group.group(1)).append("'\n");
        }
        return result.toString();
    }
}
