package com.errorpurifier.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectContextCollectorTest {
    @Test
    void neverCopiesWholeBuildLinesOrInlineSecrets() {
        String metadata = ProjectContextCollector.buildMetadata("""
                group = "org.example"
                id("org.springframework.boot") version "4.1.4" // secret=canary
                languageVersion.set(JavaLanguageVersion.of(21))
                kotlin("jvm")
                compileOnly("org.projectlombok:lombok")
                """);
        assertEquals("org.springframework.boot:\norg.jetbrains.kotlin\nlombok\nsourceCompatibility=21\ngroup='org.example'\n", metadata);
        assertEquals("org.springframework.boot:\nsourceCompatibility=17\n",
                ProjectContextCollector.buildMetadata("<project><java.version>17</java.version><name>spring-boot</name><password>canary</password></project>"));
    }
}
