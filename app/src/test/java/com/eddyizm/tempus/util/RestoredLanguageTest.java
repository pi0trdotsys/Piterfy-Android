package com.eddyizm.tempus.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Locale;

import org.junit.Test;

public class RestoredLanguageTest {
    private static boolean outdated(String screen, String expected) {
        return RestoredLanguage.outdated(Locale.forLanguageTag(screen), Locale.forLanguageTag(expected));
    }

    @Test
    public void screenInThePreviousLanguageIsOutdated() {
        assertTrue(outdated("pl-PL", "en-US"));
        assertTrue(outdated("en-US", "pl"));
    }

    @Test
    public void screenInTheChosenLanguageStays() {
        assertFalse(outdated("pl", "pl"));
        assertFalse(outdated("en-US-u-fw-mon", "en-US"));
        assertFalse(RestoredLanguage.outdated(null, Locale.ENGLISH));
        assertFalse(RestoredLanguage.outdated(Locale.ENGLISH, null));
    }
}
