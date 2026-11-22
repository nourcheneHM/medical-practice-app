package com.cabinet.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.crypto.EncryptionException.AuthenticationFailedException;
import com.cabinet.common.crypto.EncryptionException.UnknownKeyException;
import com.cabinet.common.crypto.EncryptionException.UnsupportedFormatException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Format v2 (Phase 4): the record id is bound into the AAD, which closes the v1 row-swap limitation. */
class FieldEncryptorV2Test {

    private static final String COLUMN = "consultation.notes";
    private static final String TEXT = "Note clinique synthétique — test";

    private final String k1 = FieldEncryptorTest.randomKey();
    private final String k2 = FieldEncryptorTest.randomKey();
    private final FieldEncryptor encryptor =
            new FieldEncryptor(FieldEncryptorTest.keyring("k1", Map.of("k1", k1, "k2", k2)));
    private final UUID row = UUID.randomUUID();

    @Test
    void roundTripWithV2Header() {
        String stored = encryptor.encryptBound(TEXT, COLUMN, row);

        assertThat(stored).startsWith("v2:k1:").doesNotContain("clinique");
        assertThat(encryptor.decryptBound(stored, COLUMN, row)).isEqualTo(TEXT);
        assertThat(encryptor.encryptBound(null, COLUMN, row)).isNull();
        assertThat(encryptor.decryptBound(null, COLUMN, row)).isNull();
        assertThat(encryptor.encryptBound(TEXT, COLUMN, row)).isNotEqualTo(stored);
    }

    @Test
    void valueCopiedToAnotherRowOrColumnDoesNotDecrypt() {
        String stored = encryptor.encryptBound(TEXT, COLUMN, row);

        assertThatThrownBy(() -> encryptor.decryptBound(stored, COLUMN, UUID.randomUUID()))
                .isInstanceOf(AuthenticationFailedException.class);
        assertThatThrownBy(() -> encryptor.decryptBound(stored, "consultation.diagnosis", row))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    @Test
    void formatsAreNotInterchangeable() {
        String v1 = encryptor.encrypt(TEXT, COLUMN);
        String v2 = encryptor.encryptBound(TEXT, COLUMN, row);

        assertThatThrownBy(() -> encryptor.decryptBound(v1, COLUMN, row))
                .isInstanceOf(UnsupportedFormatException.class);
        assertThatThrownBy(() -> encryptor.decrypt(v2, COLUMN)).isInstanceOf(EncryptionException.class);
        // v1 is unchanged
        assertThat(encryptor.decrypt(v1, COLUMN)).isEqualTo(TEXT);
    }

    @Test
    void keyRotationAndUnknownKeys() {
        String withK1 = encryptor.encryptBound(TEXT, COLUMN, row);
        FieldEncryptor rotated = new FieldEncryptor(FieldEncryptorTest.keyring("k2", Map.of("k1", k1, "k2", k2)));
        assertThat(rotated.decryptBound(withK1, COLUMN, row)).isEqualTo(TEXT);
        assertThat(rotated.encryptBound(TEXT, COLUMN, row)).startsWith("v2:k2:");

        FieldEncryptor withoutK1 = new FieldEncryptor(FieldEncryptorTest.keyring("k2", Map.of("k2", k2)));
        assertThatThrownBy(() -> withoutK1.decryptBound(withK1, COLUMN, row))
                .isInstanceOf(UnknownKeyException.class);
    }

    @Test
    void recordIdIsRequired() {
        assertThatThrownBy(() -> encryptor.encryptBound(TEXT, COLUMN, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void filesAreBoundToTheirRecordAndTamperingIsDetected() {
        byte[] file = "%PDF-1.7 synthetic".getBytes(StandardCharsets.US_ASCII);
        byte[] stored = encryptor.encryptBytesBound(file, "medical_document.file", row);

        assertThat(new String(stored, 0, 6, StandardCharsets.US_ASCII)).isEqualTo("v2:k1:");
        assertThat(encryptor.decryptBytesBound(stored, "medical_document.file", row)).isEqualTo(file);
        assertThatThrownBy(() -> encryptor.decryptBytesBound(stored, "medical_document.file", UUID.randomUUID()))
                .isInstanceOf(AuthenticationFailedException.class);

        byte[] tampered = stored.clone();
        tampered[tampered.length - 1] ^= 1;
        assertThatThrownBy(() -> encryptor.decryptBytesBound(tampered, "medical_document.file", row))
                .isInstanceOf(AuthenticationFailedException.class);
    }
}
