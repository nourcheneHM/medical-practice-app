package com.cabinet.assistant.help;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.assistant.Language;
import org.junit.jupiter.api.Test;

/** Help assistant rules that need no model: emergency detection, answer language, screen names (G-33). */
class HelpAssistantRulesTest {

    @Test
    void emergenciesAreDetectedInFrenchEnglishAndGerman() {
        assertThat(HelpAssistantService.looksLikeEmergency("J'ai une douleur thoracique depuis une heure")).isTrue();
        assertThat(HelpAssistantService.looksLikeEmergency("I can't breathe")).isTrue();
        assertThat(HelpAssistantService.looksLikeEmergency("Ich habe starke Brustschmerzen")).isTrue();
        assertThat(HelpAssistantService.looksLikeEmergency("Comment annuler mon rendez-vous ?")).isFalse();
        // Ordinary vocabulary is not an emergency.
        assertThat(HelpAssistantService.looksLikeEmergency("Where do I change my emergency contact?")).isFalse();
    }

    @Test
    void fixedMessagesExistInEveryLanguage() {
        for (Language l : Language.values()) {
            assertThat(HelpAssistantService.EMERGENCY_MESSAGE.get(l)).contains("190");
            assertThat(HelpAssistantService.NOT_COVERED_MESSAGE.get(l)).isNotBlank();
        }
    }

    @Test
    void theModelIsToldToAnswerInTheChosenLanguage() {
        assertThat(HelpAssistantService.systemPrompt("patient", Language.DE)).contains("Answer in German");
        assertThat(HelpAssistantService.systemPrompt("doctor", Language.FR)).contains("Answer in French").contains("role: doctor");
        assertThat(Language.of("EN")).isEqualTo(Language.EN);
        assertThat(Language.of("xx")).isEqualTo(Language.FR);
        assertThat(Language.of(null)).isEqualTo(Language.FR);
    }

    @Test
    void screenNamesAreTheLabelsOfTheUserInterface() {
        UiLabels labels = new UiLabels();
        assertThat(labels.apply("Open {{menu.myAppointments}}.", Language.FR)).isEqualTo("Open \"Mes rendez-vous\".");
        assertThat(labels.apply("Open {{menu.myAppointments}}.", Language.EN)).isEqualTo("Open \"My appointments\".");
        assertThat(labels.apply("Open {{menu.myAppointments}}.", Language.DE)).isEqualTo("Open \"Meine Termine\".");
        assertThat(labels.apply("Unknown {{no.such.key}} stays readable.", Language.EN)).contains("no.such.key");
    }
}
