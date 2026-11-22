package com.cabinet.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Name comparison used for duplicates and linking, and the masked e-mail of admin views. */
class MatchingRulesTest {

    @Test
    void namesCompareIgnoringAccentsCaseApostrophesAndSpaces() {
        assertThat(NameMatching.same("Bén  Sálah", " ben salah ")).isTrue();
        assertThat(NameMatching.same("Éloïse", "ELOISE")).isTrue();
        assertThat(NameMatching.same("N’Diaye", "n'diaye")).isTrue();
        assertThat(NameMatching.same("Leïla", "Leila")).isTrue();
        assertThat(NameMatching.same("Ben Salah", "Bensalah")).isFalse();
        assertThat(NameMatching.same("Sami", "Samir")).isFalse();
        assertThat(NameMatching.key(null)).isEmpty();
    }

    @Test
    void emailsAreMaskedKeepingTheFirstCharacterAndTheDomain() {
        assertThat(EmailMasking.mask("amira.bensalah@gmail.com")).isEqualTo("a***@gmail.com");
        assertThat(EmailMasking.mask("x@cabinet.tn")).isEqualTo("x***@cabinet.tn");
        assertThat(EmailMasking.mask(null)).isNull();
        assertThat(EmailMasking.mask("")).isNull();
        assertThat(EmailMasking.mask("no-at-sign")).isEqualTo("***");
    }
}
