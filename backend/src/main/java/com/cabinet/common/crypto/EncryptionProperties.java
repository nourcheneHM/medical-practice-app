package com.cabinet.common.crypto;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Encryption keyring settings ({@code app.encryption.*}).
 * <pre>
 *   APP_ENCRYPTION_ACTIVE_KEY_ID=k1
 *   APP_ENCRYPTION_KEYS_K1=&lt;Base64 of exactly 32 random bytes&gt;
 * </pre>
 * Validation (and the error messages, which never contain key material) is done by {@link Keyring}.
 */
@ConfigurationProperties(prefix = "app.encryption")
public record EncryptionProperties(String activeKeyId, Map<String, String> keys) {

    /** Never print key material, even in debug output. */
    @Override
    public String toString() {
        return "EncryptionProperties[activeKeyId=" + activeKeyId + ", keyIds="
                + (keys == null ? "[]" : keys.keySet()) + "]";
    }
}
