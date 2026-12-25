package com.amilenafrica.icca.sync;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Consent status of a submission: YES, NO, MISSING (asked but not recorded), or null when the form asks none. */
public final class Consent {
    private Consent() {}

    public static final List<String> YES_VALUES = List.of("yes", "y", "1", "true", "ok", "agree", "agreed", "consent",
            "consented", "i_agree", "accept", "accepted");
    private static final Pattern FIELD = Pattern.compile("(^|_)consent(ed)?($|_)");

    public static boolean looksLikeConsentField(String name, String type) {
        return name != null && FIELD.matcher(name.toLowerCase(Locale.ROOT)).find()
                && List.of("select_one", "acknowledge", "boolean", "select_multiple", "integer", "calculate").contains(type);
    }

    public static String status(String value) {
        if (value == null || value.isBlank()) return "MISSING";
        return YES_VALUES.contains(value.trim().toLowerCase(Locale.ROOT)) ? "YES" : "NO";
    }
}
