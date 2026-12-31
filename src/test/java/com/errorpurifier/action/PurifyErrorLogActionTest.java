package com.errorpurifier.action;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PurifyErrorLogActionTest {

    @Test
    void sendsOnlySelectedConsoleTextWhenSelectionExists() {
        AtomicInteger fullLogReads = new AtomicInteger();
        PurifyErrorLogAction.AnalysisInput input = PurifyErrorLogAction.selectAnalysisInput(
                "selected failure",
                () -> {
                    fullLogReads.incrementAndGet();
                    return "first line\nsecret outside selection\nselected failure";
                }
        );

        assertEquals("selected failure", input.logPayload());
        assertTrue(input.selected());
        assertEquals(0, fullLogReads.get());
    }

    @Test
    void sendsFullConsoleWhenSelectionDoesNotExist() {
        PurifyErrorLogAction.AnalysisInput input = PurifyErrorLogAction.selectAnalysisInput(
                null,
                () -> "full console log"
        );

        assertEquals("full console log", input.logPayload());
        assertFalse(input.selected());
    }

    @Test
    void neverReadsFullLogWhenSelectionIsBlank() {
        PurifyErrorLogAction.AnalysisInput input = PurifyErrorLogAction.selectAnalysisInput(
                "   ", () -> { throw new AssertionError("Full console read"); });
        assertTrue(input.logPayload().isBlank());
        assertTrue(input.selected());
    }

    @Test
    void acceptsLogAtOneMillionCharacterBoundary() {
        assertFalse(PurifyErrorLogAction.exceedsLogPayloadLimit("x".repeat(1_000_000)));
    }

    @Test
    void rejectsLogAboveOneMillionCharacterBoundary() {
        assertTrue(PurifyErrorLogAction.exceedsLogPayloadLimit("x".repeat(1_000_001)));
    }
}
