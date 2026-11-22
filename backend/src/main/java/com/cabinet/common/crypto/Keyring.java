package com.cabinet.common.crypto;

import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Validated set of AES-256 keys indexed by key id, plus the id of the key used for new encryptions.
 * Construction fails (and therefore application startup fails) when:
 * no key exists, the active id is missing or not in the keyring, a key id contains characters other than
 * lowercase letters, digits and underscores, a key is not Base64 of exactly 32 bytes, or two ids share the same key.
 * Error messages name key ids only, never key material.
 */
public final class Keyring {

    static final int KEY_BYTES = 32;
    /** Lowercase letters, digits, underscore: never ':' or '|', so headers and AAD stay unambiguous. */
    static final Pattern KEY_ID = Pattern.compile("[a-z0-9_]{1,32}");

    private final String activeKeyId;
    private final Map<String, SecretKey> keys;

    private Keyring(String activeKeyId, Map<String, SecretKey> keys) {
        this.activeKeyId = activeKeyId;
        this.keys = Collections.unmodifiableMap(keys);
    }

    public static Keyring from(EncryptionProperties props) {
        Map<String, String> encoded = props.keys() == null ? Map.of() : props.keys();
        if (encoded.isEmpty()) {
            throw new IllegalStateException("Encryption keyring is empty: set APP_ENCRYPTION_KEYS_<ID> "
                    + "(for example APP_ENCRYPTION_KEYS_K1) to the Base64 of 32 random bytes");
        }
        String active = props.activeKeyId();
        if (active == null || active.isBlank()) {
            throw new IllegalStateException("APP_ENCRYPTION_ACTIVE_KEY_ID is not set");
        }

        Map<String, SecretKey> keys = new LinkedHashMap<>();
        Map<String, byte[]> raw = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : encoded.entrySet()) {
            String id = entry.getKey();
            if (!KEY_ID.matcher(id).matches()) {
                throw new IllegalStateException("Invalid encryption key id '" + sanitize(id)
                        + "': use lowercase letters, digits and underscores only (for example k1)");
            }
            byte[] bytes = decode(id, entry.getValue());
            for (Map.Entry<String, byte[]> other : raw.entrySet()) {
                if (Arrays.equals(other.getValue(), bytes)) {
                    throw new IllegalStateException("Encryption keys '" + other.getKey() + "' and '" + id
                            + "' are identical: every key id must have its own key");
                }
            }
            raw.put(id, bytes);
            keys.put(id, new SecretKeySpec(bytes, "AES"));
        }
        if (!keys.containsKey(active)) {
            throw new IllegalStateException("Active encryption key id '" + sanitize(active)
                    + "' is not in the keyring (configured ids: " + keys.keySet() + ")");
        }
        return new Keyring(active, keys);
    }

    /** Test seam only: builds a keyring WITHOUT the startup rules (e.g. two ids sharing the same key bytes). */
    static Keyring unchecked(String activeKeyId, Map<String, SecretKey> keys) {
        return new Keyring(activeKeyId, new LinkedHashMap<>(keys));
    }

    private static byte[] decode(String id, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Encryption key '" + id + "' is empty");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(value.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Encryption key '" + id + "' is not valid standard Base64");
        }
        if (bytes.length != KEY_BYTES) {
            throw new IllegalStateException("Encryption key '" + id + "' must decode to exactly " + KEY_BYTES
                    + " bytes (AES-256), got " + bytes.length);
        }
        return bytes;
    }

    /** Ids come from configuration; keep log/exception text printable and short. */
    private static String sanitize(String id) {
        String s = id == null ? "null" : id.replaceAll("[^A-Za-z0-9_.-]", "?");
        return s.length() > 32 ? s.substring(0, 32) + "..." : s;
    }

    public String activeKeyId() {
        return activeKeyId;
    }

    public SecretKey activeKey() {
        return keys.get(activeKeyId);
    }

    public Optional<SecretKey> key(String keyId) {
        return Optional.ofNullable(keys.get(keyId));
    }
}
