package com.errorpurifier.service;

import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters;
import com.intellij.util.xmlb.XmlSerializer;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.errorpurifier.service.LlmProvider.*;
import static org.junit.jupiter.api.Assertions.*;

class ErrorPurifierSettingsTest {
    private ErrorPurifierSettings reload(ErrorPurifierSettings original) {
        var stored = XmlSerializer.serialize(original.getState(), new SkipDefaultValuesSerializationFilters());
        ErrorPurifierSettings loaded = new ErrorPurifierSettings();
        loaded.loadState(XmlSerializer.deserialize(stored, ErrorPurifierSettings.class));
        return loaded;
    }

    @Test
    void legacyAndDraftModelsSurviveSwitchesAndRestart() {
        var legacy = new ErrorPurifierSettings();
        legacy.provider = OPENAI.name();
        legacy.model = "custom-economy";
        var migrated = reload(legacy);
        migrated.saveModels(GEMINI, Map.of(GEMINI, "gemini-2.5-flash-lite", CLAUDE, "custom-sonnet"));
        var restored = reload(migrated);
        assertEquals("custom-economy", restored.modelFor(OPENAI));
        assertEquals("custom-sonnet", restored.modelFor(CLAUDE));
        assertEquals("gemini-2.5-flash-lite", restored.resolvedModel());
        restored.saveModels(OPENAI, Map.of());
        assertEquals("custom-economy", reload(restored).resolvedModel());
    }

    @Test
    void omittedLegacyOpenAiModelDoesNotImplicitlyChangePrice() {
        var legacy = new ErrorPurifierSettings();
        legacy.provider = OPENAI.name();
        var restored = reload(legacy);
        assertTrue(OPENAI.isRetired(restored.resolvedModel()));
        restored.saveModels(GEMINI, Map.of());
        assertTrue(OPENAI.isRetired(reload(restored).modelFor(OPENAI)));
    }
}
