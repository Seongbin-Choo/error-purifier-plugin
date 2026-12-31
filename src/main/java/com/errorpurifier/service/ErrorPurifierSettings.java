package com.errorpurifier.service;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

@State(name = "ErrorPurifierSettings", storages = @Storage("errorPurifier.xml"))
@Service(Service.Level.APP)
public final class ErrorPurifierSettings implements PersistentStateComponent<ErrorPurifierSettings> {

    public String backendUrl = "http://localhost:8080";
    public String provider = LlmProvider.GEMINI.name();
    // Keep the legacy field readable until settings are explicitly saved in the new format.
    public String model = "";
    public Map<String, String> models = new LinkedHashMap<>();
    public String analysisMode = AnalysisMode.FAST.name();
    public String privacyConsentVersion = "";

    public static ErrorPurifierSettings getInstance() {
        return ApplicationManager.getApplication().getService(ErrorPurifierSettings.class);
    }

    @Override
    public @Nullable ErrorPurifierSettings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull ErrorPurifierSettings state) {
        XmlSerializerUtil.copyBean(state, this);
        if (selectedProvider() == LlmProvider.OPENAI && !models.containsKey(provider)
                && (model == null || model.isBlank())) {
            // Older OpenAI settings could omit a blank field to mean the retired default.
            model = "gpt-5-mini";
        }
    }

    public String apiBaseUrl() {
        return backendUrl.replaceAll("/+$", "") + "/api/v1";
    }

    public LlmProvider selectedProvider() {
        try {
            return LlmProvider.valueOf(provider);
        } catch (IllegalArgumentException exception) {
            return LlmProvider.GEMINI;
        }
    }

    public String resolvedModel() {
        return modelFor(selectedProvider());
    }

    String modelFor(LlmProvider requested) {
        String saved = models.get(requested.name());
        if (saved == null && requested == selectedProvider()) saved = model;
        return saved == null || saved.isBlank() ? requested.defaultModel() : saved.trim();
    }

    void saveModels(LlmProvider selected, Map<LlmProvider, String> edits) {
        // Migrate the old single value before a switch can change its owner.
        models.put(provider, resolvedModel());
        edits.forEach((key, value) -> models.put(key.name(),
                value.isBlank() ? key.defaultModel() : value.trim()));
        provider = selected.name();
        model = "";
    }

    public AnalysisMode selectedAnalysisMode() {
        try {
            return AnalysisMode.valueOf(analysisMode);
        } catch (IllegalArgumentException | NullPointerException exception) {
            return AnalysisMode.FAST;
        }
    }
}
