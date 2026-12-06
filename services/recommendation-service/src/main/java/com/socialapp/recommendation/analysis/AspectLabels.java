package com.socialapp.recommendation.analysis;

import java.text.Normalizer;
import java.util.Locale;

/** The single definition of "same label": Unicode NFC, trimmed, inner whitespace collapsed, lower case. */
public final class AspectLabels {

    private AspectLabels() {
    }

    public static String normalize(String label) {
        return Normalizer.normalize(label, Normalizer.Form.NFC).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
