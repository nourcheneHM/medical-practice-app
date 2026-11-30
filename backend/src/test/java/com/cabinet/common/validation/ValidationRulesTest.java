package com.cabinet.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Password policy, name rule and phone rule shared by every endpoint and the bootstrap. */
class ValidationRulesTest {

    @Test
    void passwordPolicy() {
        assertThat(PasswordPolicy.isValid("abcdefghi1")).isTrue();                 // 10 chars
        assertThat(PasswordPolicy.isValid("a1" + "x".repeat(126))).isTrue();       // 128 chars
        assertThat(PasswordPolicy.isValid("éèàçùô1234")).isTrue();                 // accented letters
        assertThat(PasswordPolicy.isValid("abcdefgh1")).isFalse();                 // 9 chars
        assertThat(PasswordPolicy.isValid("a1" + "x".repeat(127))).isFalse();      // 129 chars
        assertThat(PasswordPolicy.isValid("abcdefghijk")).isFalse();               // no digit
        assertThat(PasswordPolicy.isValid("12345678901")).isFalse();               // no letter
        assertThat(PasswordPolicy.isValid(null)).isFalse();
    }

    /** The samples of the frontend test (review L2): both sides must give the same answer. */
    @Test
    void passwordPolicyCountsCodePointsAndAcceptsAnyDecimalDigit() {
        assertThat(PasswordPolicy.isValid("Abcdefghi١")).isTrue();                     // Arabic-Indic digit
        assertThat(PasswordPolicy.isValid("Abcdefg1😀")).isFalse();               // 9 code points, 10 UTF-16 units
        assertThat(PasswordPolicy.isValid("Abcdefgh1😀")).isTrue();               // 10 code points
        String max = "a1" + "😀".repeat(126);                                      // 128 code points
        assertThat(PasswordPolicy.isValid(max)).isTrue();
        assertThat(PasswordPolicy.isValid(max + "x")).isFalse();
        assertThat(PasswordPolicy.isValid("Abcdefghij")).isFalse();                         // no digit
    }

    @Test
    void personNames() {
        for (String ok : new String[] {"Amira", "Ben Salah", "Jean-Pierre", "O'Brien", "N’Diaye", "St. John",
                "Éloïse", "Prénom à renseigner", "Nom à renseigner", "Administrateur", "Initial", "  Alice  ",
                "x".repeat(100)}) {
            assertThat(PersonNames.isValid(ok)).as(ok).isTrue();
        }
        for (String bad : new String[] {"", "   ", "\t", "x".repeat(101), "12345", "Alice2", "-", "' .",
                "Alice<script>", "a_b", "Robert'); DROP TABLE users;--"}) {
            assertThat(PersonNames.isValid(bad)).as(bad).isFalse();
        }
        assertThat(PersonNames.isValid(null)).isFalse();
        assertThat(PersonNames.normalize("  Jean   Pierre ")).isEqualTo("Jean Pierre");
    }

    @Test
    void phoneNumbersUseTheGeneralE164Syntax() {
        for (String ok : new String[] {"+21612345678", "+33612345678", "+16505551234", "+447911123456"}) {
            assertThat(PhoneNumbers.isValid(ok)).as(ok).isTrue();
        }
        for (String bad : new String[] {"21612345678", "+021612345678", "+216 12 345 678", "+216-12345678",
                "+1234567890123456", "+", "", "0612345678", "+216abc"}) {
            assertThat(PhoneNumbers.isValid(bad)).as(bad).isFalse();
        }
        // Syntax alone has no arbitrary minimum length; the "possible number" check rejects impossible lengths.
        assertThat(PhoneNumbers.isE164Syntax("+12")).isTrue();
        assertThat(PhoneNumbers.isValid("+12")).isFalse();
        assertThat(PhoneNumbers.isValid("+2161234")).isFalse();   // too short for Tunisia
    }
}
