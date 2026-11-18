package com.cabinet.common.validation;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Comparison key for person names: accents removed, lowercase, typographic apostrophe unified, whitespace
 * collapsed. "Bén  Sálah" and "ben salah" have the same key. Used for duplicate detection and account linking.
 */
public final class NameMatching {

    private NameMatching() {
    }

    public static String key(String name) {
        if (name == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return decomposed.replace('’', '\'').toLowerCase(Locale.ROOT).strip().replaceAll("\\s+", " ");
    }

    public static boolean same(String a, String b) {
        return key(a).equals(key(b));
    }
}
