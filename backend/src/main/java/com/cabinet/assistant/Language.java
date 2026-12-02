package com.cabinet.assistant;

import java.util.Locale;

/** Languages of the user interface; the assistant answers in the one chosen by the user. */
public enum Language {
    FR("French"), EN("English"), DE("German");

    private final String englishName;

    Language(String englishName) {
        this.englishName = englishName;
    }

    /** Name given to the model in its instructions ("Answer in German"). */
    public String englishName() {
        return englishName;
    }

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** "fr", "en", "de" (any case); anything else, or nothing, is French, the practice's language. */
    public static Language of(String code) {
        if (code == null) {
            return FR;
        }
        return switch (code.strip().toLowerCase(Locale.ROOT)) {
            case "en" -> EN;
            case "de" -> DE;
            default -> FR;
        };
    }
}
