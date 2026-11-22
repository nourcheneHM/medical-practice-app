package com.cabinet.common.validation;

import java.util.regex.Pattern;

/**
 * First/last name rule: after trimming, 1 to 100 characters, at least one letter, and only letters
 * (accents included), spaces, hyphens, apostrophes (' and ’) and periods.
 */
public final class PersonNames {

    public static final int MAX_LENGTH = 100;
    public static final String MESSAGE =
            "must be 1 to 100 characters: letters, spaces, hyphens, apostrophes and periods, with at least one letter";
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{M} .'’-]+");
    private static final Pattern HAS_LETTER = Pattern.compile(".*\\p{L}.*");

    private PersonNames() {
    }

    public static boolean isValid(String name) {
        if (name == null) {
            return false;
        }
        String trimmed = name.strip();
        int length = trimmed.codePointCount(0, trimmed.length());
        return length >= 1 && length <= MAX_LENGTH
                && ALLOWED.matcher(trimmed).matches()
                && HAS_LETTER.matcher(trimmed).matches();
    }

    /** Normalised form stored in the database: trimmed, inner whitespace collapsed. */
    public static String normalize(String name) {
        return name == null ? null : name.strip().replaceAll("\\s+", " ");
    }
}
