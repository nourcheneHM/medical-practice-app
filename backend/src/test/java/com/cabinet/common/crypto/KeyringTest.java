package com.cabinet.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** Startup validation of the keyring, and binding from environment variables. */
class KeyringTest {

    private static final String K1 = FieldEncryptorTest.randomKey();
    private static final String K2 = FieldEncryptorTest.randomKey();

    private static void assertRejected(String active, Map<String, String> keys, String messagePart) {
        assertThatThrownBy(() -> Keyring.from(new EncryptionProperties(active, keys)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(messagePart)
                .satisfies(e -> {
                    // Never any key material in the message.
                    for (String value : keys == null ? java.util.List.<String>of() : keys.values()) {
                        if (value != null && !value.isBlank()) {
                            assertThat(e.getMessage()).doesNotContain(value);
                        }
                    }
                });
    }

    @Test
    void validKeyringExposesTheActiveKey() {
        Keyring keyring = Keyring.from(new EncryptionProperties("k2", Map.of("k1", K1, "k2", K2)));
        assertThat(keyring.activeKeyId()).isEqualTo("k2");
        assertThat(keyring.activeKey().getEncoded()).isEqualTo(Base64.getDecoder().decode(K2));
        assertThat(keyring.key("k1")).isPresent();
        assertThat(keyring.key("k3")).isEmpty();
    }

    @Test
    void everyInvalidConfigurationStopsStartup() {
        assertRejected("k1", Map.of(), "keyring is empty");
        assertRejected("k1", null, "keyring is empty");
        assertRejected(null, Map.of("k1", K1), "APP_ENCRYPTION_ACTIVE_KEY_ID");
        assertRejected(" ", Map.of("k1", K1), "APP_ENCRYPTION_ACTIVE_KEY_ID");
        assertRejected("k2", Map.of("k1", K1), "not in the keyring");
        assertRejected("k1", Map.of("k1", "not base64 at all!"), "not valid standard Base64");
        assertRejected("k1", Map.of("k1", Base64.getEncoder().encodeToString(new byte[16])), "exactly 32 bytes");
        assertRejected("k1", Map.of("k1", Base64.getEncoder().encodeToString(new byte[33])), "exactly 32 bytes");
        assertRejected("k1", Map.of("k1", ""), "is empty");
        assertRejected("k1", Map.of("k1", K1, "k2", K1), "identical");
        assertRejected("K1", Map.of("K1", K1), "Invalid encryption key id");
        assertRejected("k:1", Map.of("k:1", K1), "Invalid encryption key id");
        assertRejected("k|1", Map.of("k|1", K1), "Invalid encryption key id");
    }

    @Test
    void keysBindFromEnvironmentVariables() {
        Map<String, Object> env = new HashMap<>();
        env.put("APP_ENCRYPTION_ACTIVE_KEY_ID", "k1");
        env.put("APP_ENCRYPTION_KEYS_K1", K1);
        env.put("APP_ENCRYPTION_KEYS_K2", K2);
        SystemEnvironmentPropertySource source = new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env);

        EncryptionProperties props = new Binder(ConfigurationPropertySources.from(source))
                .bind("app.encryption", EncryptionProperties.class).get();

        assertThat(props.activeKeyId()).isEqualTo("k1");
        assertThat(props.keys()).containsOnlyKeys("k1", "k2");
        assertThat(Keyring.from(props).activeKey().getEncoded()).isEqualTo(Base64.getDecoder().decode(K1));
        assertThat(props.toString()).doesNotContain(K1).doesNotContain(K2);
    }
}
