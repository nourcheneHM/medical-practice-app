package com.cabinet.assistant.help;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request and answer of the help assistant. Names are unique in the OpenAPI document. */
public final class HelpDtos {

    private HelpDtos() {
    }

    /** @param language fr, en or de: the language of the answer (French when absent) */
    public record HelpQuestion(@NotBlank @Size(max = 500) String question,
                               @Pattern(regexp = "(?i)fr|en|de") String language) {
    }

    /**
     * @param kind        ANSWER (from the guide), NOT_COVERED (the guide is silent) or EMERGENCY (fixed safety message)
     * @param aiGenerated true when the language model wrote the text, so the screen labels it
     * @param sources     the guide pages used, best first, so the user can check the answer
     */
    public record HelpAnswer(Kind kind, String answer, boolean aiGenerated, List<HelpSource> sources) {
    }

    public enum Kind {
        ANSWER, NOT_COVERED, EMERGENCY
    }

    public record HelpSource(String id, String title, String section, double score) {
    }
}
