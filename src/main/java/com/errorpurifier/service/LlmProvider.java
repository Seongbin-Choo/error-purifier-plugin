package com.errorpurifier.service;

public enum LlmProvider {
    GEMINI("Gemini", "gemini-3.5-flash-lite"),
    OPENAI("OpenAI", "gpt-6.1-terra"),
    CLAUDE("Claude", "claude-sonnet-5");

    private final String displayName;
    private final String defaultModel;

    LlmProvider(String displayName, String defaultModel) {
        this.displayName = displayName;
        this.defaultModel = defaultModel;
    }

    public String displayName() {
        return displayName;
    }

    public boolean isRetired(String model) {
        return this == OPENAI && ("gpt-5-mini".equals(model) || "gpt-5-mini-2025-08-07".equals(model));
    }

    public String defaultModel() {
        return defaultModel;
    }
}
