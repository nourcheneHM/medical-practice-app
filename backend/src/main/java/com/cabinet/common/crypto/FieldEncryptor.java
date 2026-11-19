package com.cabinet.common.crypto;

import com.cabinet.common.crypto.EncryptionException.AuthenticationFailedException;
import com.cabinet.common.crypto.EncryptionException.MalformedValueException;
import com.cabinet.common.crypto.EncryptionException.UnknownKeyException;
import com.cabinet.common.crypto.EncryptionException.UnsupportedFormatException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-256-GCM encryption of sensitive values at rest (used by the medical entities from Phase 4).
 *
 * <p>Text values are stored as {@code v1:<keyId>:<Base64(IV || ciphertext || tag)>}; binary values (document
 * files) as the ASCII header {@code v1:<keyId>:} followed by the raw {@code IV || ciphertext || tag} bytes.
 * The GCM additional authenticated data is the UTF-8 text {@code <format>|<keyId>|<column>} built from the
 * header as read, so the format version, the key id and the column name are all authenticated:
 * <ul>
 *   <li>layer 1: an unsupported format or unknown key id is rejected before decryption;</li>
 *   <li>layer 2: any header change that passes layer 1 changes the AAD, so GCM authentication fails.</li>
 * </ul>
 * Known, accepted limit: the row id is not bound, so two values of the same column can be swapped by someone
 * with write access to the database (to be reviewed in Phase 4; see docs/security.md).
 */
public class FieldEncryptor {

    static final String FORMAT = "v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    /** Column names: lowercase letters, digits, underscores and at most one dot (e.g. consultation.notes). */
    private static final Pattern COLUMN = Pattern.compile("[a-z0-9_]+(\\.[a-z0-9_]+)?");
    private static final Pattern FORMAT_SYNTAX = Pattern.compile("v[0-9]{1,3}");

    private final Keyring keyring;
    private final SecureRandom random = new SecureRandom();

    public FieldEncryptor(Keyring keyring) {
        this.keyring = keyring;
    }

    // ---------------------------------------------------------------- text values

    public String encrypt(String plaintext, String column) {
        if (plaintext == null) {
            return null;
        }
        String keyId = keyring.activeKeyId();
        byte[] payload = seal(FORMAT, keyId, keyring.activeKey(), plaintext.getBytes(StandardCharsets.UTF_8), column);
        return FORMAT + ":" + keyId + ":" + Base64.getEncoder().encodeToString(payload);
    }

    public String decrypt(String stored, String column) {
        if (stored == null) {
            return null;
        }
        String[] parts = stored.split(":", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new MalformedValueException("Encrypted value must have the form <format>:<keyId>:<payload>");
        }
        byte[] payload;
        try {
            payload = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new MalformedValueException("Encrypted payload is not valid Base64");
        }
        return new String(openChecked(parts[0], parts[1], payload, column), StandardCharsets.UTF_8);
    }

    /** Key id of a stored value, read from its plain-text header (used by the rotation job and checks). */
    public static String keyIdOf(String stored) {
        String[] parts = stored.split(":", 3);
        if (parts.length != 3) {
            throw new MalformedValueException("Encrypted value must have the form <format>:<keyId>:<payload>");
        }
        return parts[1];
    }

    // ---------------------------------------------------------------- binary values (documents)

    public byte[] encryptBytes(byte[] plaintext, String column) {
        String keyId = keyring.activeKeyId();
        byte[] header = (FORMAT + ":" + keyId + ":").getBytes(StandardCharsets.US_ASCII);
        byte[] payload = seal(FORMAT, keyId, keyring.activeKey(), plaintext, column);
        return ByteBuffer.allocate(header.length + payload.length).put(header).put(payload).array();
    }

    public byte[] decryptBytes(byte[] stored, String column) {
        int first = indexOf(stored, 0);
        int second = first < 0 ? -1 : indexOf(stored, first + 1);
        if (first <= 0 || second <= first + 1) {
            throw new MalformedValueException("Encrypted file must start with <format>:<keyId>:");
        }
        String format = new String(stored, 0, first, StandardCharsets.US_ASCII);
        String keyId = new String(stored, first + 1, second - first - 1, StandardCharsets.US_ASCII);
        byte[] payload = Arrays.copyOfRange(stored, second + 1, stored.length);
        return openChecked(format, keyId, payload, column);
    }

    private static int indexOf(byte[] data, int from) {
        int limit = Math.min(data.length, from + 40);   // headers are short; never scan the whole file
        for (int i = from; i < limit; i++) {
            if (data[i] == ':') {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- cipher steps

    /** Layer 1 (header checks), then layer 2 (GCM with the AAD built from the header as read). */
    private byte[] openChecked(String format, String keyId, byte[] payload, String column) {
        if (!FORMAT.equals(format)) {
            throw new UnsupportedFormatException(FORMAT_SYNTAX.matcher(format).matches() ? format : "(invalid)");
        }
        if (!Keyring.KEY_ID.matcher(keyId).matches()) {
            throw new MalformedValueException("Encrypted value has an invalid key id");
        }
        SecretKey key = keyring.key(keyId).orElseThrow(() -> new UnknownKeyException(keyId));
        return open(format, keyId, key, payload, column);
    }

    private byte[] seal(String format, String keyId, SecretKey key, byte[] plaintext, String column) {
        requireColumn(column);
        return sealWithAad(key, plaintext, aad(format, keyId, column));
    }

    /**
     * The decryption step itself, without header checks. Package-private so a test can call it with a forged
     * format value and prove that the format is inside the AAD (not only checked by the header parser).
     */
    byte[] open(String format, String keyId, SecretKey key, byte[] payload, String column) {
        requireColumn(column);
        return openWithAad(key, payload, aad(format, keyId, column));
    }

    private byte[] sealWithAad(SecretKey key, byte[] plaintext, byte[] aad) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad);
            byte[] sealed = cipher.doFinal(plaintext);   // ciphertext || tag
            return ByteBuffer.allocate(IV_BYTES + sealed.length).put(iv).put(sealed).array();
        } catch (GeneralSecurityException e) {
            throw new EncryptionException("Encryption failed", e);
        }
    }

    private static byte[] openWithAad(SecretKey key, byte[] payload, byte[] aad) {
        if (payload.length < IV_BYTES + TAG_BYTES) {
            throw new MalformedValueException("Encrypted payload is too short");
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES));
            cipher.updateAAD(aad);
            return cipher.doFinal(payload, IV_BYTES, payload.length - IV_BYTES);
        } catch (AEADBadTagException e) {
            throw new AuthenticationFailedException(e);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException("Decryption failed", e);
        }
    }

    // ---------------------------------------------------------------- v2: bound to the record (Phase 4)

    static final String FORMAT_V2 = "v2";

    /**
     * Format {@code v2}: like v1, but the authenticated data also binds the record id:
     * {@code v2|<keyId>|<column>|<rowId>}. A value copied to another row or column no longer decrypts (closes the
     * row-swap limitation of v1). Used for medical data from Phase 4.
     */
    public String encryptBound(String plaintext, String column, UUID rowId) {
        if (plaintext == null) {
            return null;
        }
        requireColumn(column);
        String keyId = keyring.activeKeyId();
        byte[] payload = sealWithAad(keyring.activeKey(), plaintext.getBytes(StandardCharsets.UTF_8),
                aadV2(keyId, column, rowId));
        return FORMAT_V2 + ":" + keyId + ":" + Base64.getEncoder().encodeToString(payload);
    }

    public String decryptBound(String stored, String column, UUID rowId) {
        if (stored == null) {
            return null;
        }
        String[] parts = stored.split(":", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new MalformedValueException("Encrypted value must have the form <format>:<keyId>:<payload>");
        }
        byte[] payload;
        try {
            payload = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new MalformedValueException("Encrypted payload is not valid Base64");
        }
        return new String(openBound(parts[0], parts[1], payload, column, rowId), StandardCharsets.UTF_8);
    }

    /** Files: ASCII header {@code v2:<keyId>:} followed by the raw {@code IV || ciphertext || tag}. */
    public byte[] encryptBytesBound(byte[] plaintext, String column, UUID rowId) {
        requireColumn(column);
        String keyId = keyring.activeKeyId();
        byte[] header = (FORMAT_V2 + ":" + keyId + ":").getBytes(StandardCharsets.US_ASCII);
        byte[] payload = sealWithAad(keyring.activeKey(), plaintext, aadV2(keyId, column, rowId));
        return ByteBuffer.allocate(header.length + payload.length).put(header).put(payload).array();
    }

    public byte[] decryptBytesBound(byte[] stored, String column, UUID rowId) {
        int first = indexOf(stored, 0);
        int second = first < 0 ? -1 : indexOf(stored, first + 1);
        if (first <= 0 || second <= first + 1) {
            throw new MalformedValueException("Encrypted file must start with <format>:<keyId>:");
        }
        String format = new String(stored, 0, first, StandardCharsets.US_ASCII);
        String keyId = new String(stored, first + 1, second - first - 1, StandardCharsets.US_ASCII);
        byte[] payload = Arrays.copyOfRange(stored, second + 1, stored.length);
        return openBound(format, keyId, payload, column, rowId);
    }

    private byte[] openBound(String format, String keyId, byte[] payload, String column, UUID rowId) {
        requireColumn(column);
        if (!FORMAT_V2.equals(format)) {
            throw new UnsupportedFormatException(FORMAT_SYNTAX.matcher(format).matches() ? format : "(invalid)");
        }
        if (!Keyring.KEY_ID.matcher(keyId).matches()) {
            throw new MalformedValueException("Encrypted value has an invalid key id");
        }
        SecretKey key = keyring.key(keyId).orElseThrow(() -> new UnknownKeyException(keyId));
        return openWithAad(key, payload, aadV2(keyId, column, rowId));
    }

    private static byte[] aadV2(String keyId, String column, UUID rowId) {
        if (rowId == null) {
            throw new IllegalArgumentException("A record id is required for v2 encryption");
        }
        return (FORMAT_V2 + "|" + keyId + "|" + column + "|" + rowId).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] aad(String format, String keyId, String column) {
        return (format + "|" + keyId + "|" + column).getBytes(StandardCharsets.UTF_8);
    }

    private static void requireColumn(String column) {
        if (column == null || !COLUMN.matcher(column).matches()) {
            throw new IllegalArgumentException("Invalid column name for encryption context: " + column);
        }
    }
}
