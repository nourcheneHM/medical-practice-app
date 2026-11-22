package com.cabinet.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.PasswordEncoders;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordHashingTest {

    private final PasswordEncoder encoder = PasswordEncoders.argon2id();

    @Test
    void hashesWithArgon2idAndVerifies() {
        String hash = encoder.encode("correct-horse-42");

        assertThat(hash).startsWith("$argon2id$").contains("m=19456,t=2,p=1");
        assertThat(encoder.matches("correct-horse-42", hash)).isTrue();
        assertThat(encoder.matches("wrong-horse-42", hash)).isFalse();
    }

    @Test
    void usesARandomSaltPerHash() {
        String first = encoder.encode("same-password-1");
        String second = encoder.encode("same-password-1");

        assertThat(first).isNotEqualTo(second);
        assertThat(encoder.matches("same-password-1", first)).isTrue();
        assertThat(encoder.matches("same-password-1", second)).isTrue();
    }
}
