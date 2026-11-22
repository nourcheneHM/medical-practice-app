package com.cabinet.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.crypto.EncryptionException.AuthenticationFailedException;
import com.cabinet.common.crypto.EncryptionException.MalformedValueException;
import com.cabinet.common.crypto.EncryptionException.UnknownKeyException;
import com.cabinet.common.crypto.EncryptionException.UnsupportedFormatException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class FieldEncryptorTest {

    private static final String COLUMN = "consultation.notes";
    private static final String TEXT = "Allergie à la pénicilline — test synthétique";

    static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    static Keyring keyring(String active, Map<String, String> keys) {
        return Keyring.from(new EncryptionProperties(active, keys));
    }

    private final String k1 = randomKey();
    private final String k2 = randomKey();
    private final FieldEncryptor encryptor = new FieldEncryptor(keyring("k1", Map.of("k1", k1, "k2", k2)));

    // ---------------------------------------------------------------- format and round trip

    @Test
    void roundTripAndHeaderNamesFormatAndKey() {
        String stored = encryptor.encrypt(TEXT, COLUMN);

        assertThat(stored).startsWith("v1:k1:").doesNotContain("pénicilline");
        assertThat(FieldEncryptor.keyIdOf(stored)).isEqualTo("k1");
        assertThat(encryptor.decrypt(stored, COLUMN)).isEqualTo(TEXT);
        assertThat(encryptor.encrypt(null, COLUMN)).isNull();
        assertThat(encryptor.decrypt(null, COLUMN)).isNull();
    }

    @Test
    void randomIvGivesDifferentCiphertextsForTheSameValue() {
        assertThat(encryptor.encrypt(TEXT, COLUMN)).isNotEqualTo(encryptor.encrypt(TEXT, COLUMN));
    }

    @Test
    void binaryValuesUseTheSameHeaderFollowedByRawBytes() {
        byte[] file = "%PDF-1.7 fake document".getBytes(StandardCharsets.US_ASCII);
        byte[] stored = encryptor.encryptBytes(file, "document.content");

        assertThat(new String(stored, 0, 6, StandardCharsets.US_ASCII)).isEqualTo("v1:k1:");
        assertThat(encryptor.decryptBytes(stored, "document.content")).isEqualTo(file);

        stored[stored.length - 1] ^= 1;
        assertThatThrownBy(() -> encryptor.decryptBytes(stored, "document.content"))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    // ---------------------------------------------------------------- tampering (layer 2)

    @Test
    void wrongColumnFailsAuthentication() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        assertThatThrownBy(() -> encryptor.decrypt(stored, "consultation.diagnosis"))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    @Test
    void flippingOneByteOfIvCiphertextOrTagFailsAuthentication() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        byte[] payload = Base64.getDecoder().decode(stored.substring("v1:k1:".length()));
        int[] positions = {0, 11, 12, payload.length / 2, payload.length - 16, payload.length - 1};
        for (int position : positions) {
            byte[] copy = payload.clone();
            copy[position] ^= 0x01;
            String tampered = "v1:k1:" + Base64.getEncoder().encodeToString(copy);
            assertThatThrownBy(() -> encryptor.decrypt(tampered, COLUMN))
                    .as("byte %d", position)
                    .isInstanceOf(AuthenticationFailedException.class);
        }
    }

    @Test
    void keyIdChangedToAnotherExistingKeyFails() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        assertThatThrownBy(() -> encryptor.decrypt(stored.replaceFirst("^v1:k1:", "v1:k2:"), COLUMN))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    /**
     * Two ids sharing the SAME key bytes (impossible through Keyring.from, built here with the test seam):
     * changing the id must still fail authentication, proving the key id is inside the AAD.
     */
    @Test
    void keyIdIsAuthenticatedEvenWhenBothIdsHaveIdenticalKeyBytes() {
        SecretKey same = new SecretKeySpec(Base64.getDecoder().decode(k1), "AES");
        Map<String, SecretKey> keys = new LinkedHashMap<>();
        keys.put("k1", same);
        keys.put("k9", same);
        FieldEncryptor twins = new FieldEncryptor(Keyring.unchecked("k1", keys));
        String stored = twins.encrypt(TEXT, COLUMN);

        assertThatThrownBy(() -> twins.decrypt(stored.replaceFirst("^v1:k1:", "v1:k9:"), COLUMN))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    /** Calls the cipher step directly with a forged format: the format version is inside the AAD. */
    @Test
    void formatVersionIsAuthenticatedNotOnlyParsed() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        byte[] payload = Base64.getDecoder().decode(stored.substring("v1:k1:".length()));
        SecretKey key = new SecretKeySpec(Base64.getDecoder().decode(k1), "AES");

        assertThat(encryptor.open("v1", "k1", key, payload, COLUMN)).isNotEmpty();
        assertThatThrownBy(() -> encryptor.open("v2", "k1", key, payload, COLUMN))
                .isInstanceOf(AuthenticationFailedException.class);
    }

    // ---------------------------------------------------------------- header checks (layer 1)

    @Test
    void unknownKeyIdGivesASpecificError() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        assertThatThrownBy(() -> encryptor.decrypt(stored.replaceFirst("^v1:k1:", "v1:k7:"), COLUMN))
                .isInstanceOf(UnknownKeyException.class)
                .hasMessageContaining("k7");
    }

    @Test
    void unsupportedFormatGivesASpecificError() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        for (String format : new String[] {"v2", "v0"}) {
            assertThatThrownBy(() -> encryptor.decrypt(stored.replaceFirst("^v1:", format + ":"), COLUMN))
                    .isInstanceOf(UnsupportedFormatException.class)
                    .hasMessageContaining(format);
        }
    }

    @Test
    void malformedValuesAreRejected() {
        String stored = encryptor.encrypt(TEXT, COLUMN);
        String payload = stored.substring("v1:k1:".length());
        String[] malformed = {
                "", "v1", "v1:k1", "v1:k1:", ":k1:" + payload, "v1::" + payload, "v1:k1:" + payload + ":extra",
                "v1:k1:not base64!!", "v1:k1:" + Base64.getEncoder().encodeToString(new byte[20]),   // truncated
                "v1:K1:" + payload, "v1:k|1:" + payload, "v1:k.1:" + payload};
        for (String value : malformed) {
            assertThatThrownBy(() -> encryptor.decrypt(value, COLUMN))
                    .as(value)
                    .isInstanceOf(EncryptionException.class)
                    .isNotInstanceOf(AuthenticationFailedException.class);
        }
        assertThatThrownBy(() -> encryptor.decrypt("v1:K1:" + payload, COLUMN))
                .isInstanceOf(MalformedValueException.class);
    }

    @Test
    void columnNamesAreRestrictedSoTheAadIsUnambiguous() {
        for (String column : new String[] {"Consultation.notes", "a|b", "a:b", "a.b.c", "", " notes", "notes."}) {
            assertThatThrownBy(() -> encryptor.encrypt(TEXT, column)).as(column)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(encryptor.decrypt(encryptor.encrypt(TEXT, "patient_allergies"), "patient_allergies"))
                .isEqualTo(TEXT);
    }

    // ---------------------------------------------------------------- rotation

    @Test
    void rotationKeepsOldValuesReadableAndNewValuesUseTheNewKey() {
        FieldEncryptor before = new FieldEncryptor(keyring("k1", Map.of("k1", k1)));
        String old = before.encrypt(TEXT, COLUMN);

        FieldEncryptor after = new FieldEncryptor(keyring("k2", Map.of("k1", k1, "k2", k2)));
        String fresh = after.encrypt(TEXT, COLUMN);

        assertThat(after.decrypt(old, COLUMN)).isEqualTo(TEXT);
        assertThat(fresh).startsWith("v1:k2:");
        assertThat(after.decrypt(fresh, COLUMN)).isEqualTo(TEXT);
        // After retiring k1, old values report the missing key explicitly.
        FieldEncryptor retired = new FieldEncryptor(keyring("k2", Map.of("k2", k2)));
        assertThatThrownBy(() -> retired.decrypt(old, COLUMN)).isInstanceOf(UnknownKeyException.class);
    }

    @Test
    void jpaConverterBindsItsColumn() {
        EncryptedStringConverter notes = new EncryptedStringConverter(encryptor, "consultation.notes") { };
        EncryptedStringConverter diagnosis = new EncryptedStringConverter(encryptor, "consultation.diagnosis") { };

        String stored = notes.convertToDatabaseColumn(TEXT);
        assertThat(notes.convertToEntityAttribute(stored)).isEqualTo(TEXT);
        assertThatThrownBy(() -> diagnosis.convertToEntityAttribute(stored))
                .isInstanceOf(AuthenticationFailedException.class);
    }
}
