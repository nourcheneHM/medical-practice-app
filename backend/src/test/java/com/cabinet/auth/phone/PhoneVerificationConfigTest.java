package com.cabinet.auth.phone;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PhoneVerificationConfigTest {

    private final PhoneVerificationConfig config = new PhoneVerificationConfig();

    @Test
    void notConfiguredStartsAndAnswersUnavailable() {
        PhoneVerificationProvider provider = config.phoneVerificationProvider(new FirebaseProperties(""));
        assertThatThrownBy(() -> provider.verify("any"))
                .isInstanceOf(PhoneVerificationException.Unavailable.class);
    }

    @Test
    void configuredButUnreadableFileStopsStartup() {
        assertThatThrownBy(() -> config.phoneVerificationProvider(
                new FirebaseProperties("./secrets/does-not-exist-" + System.nanoTime() + ".json")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_FIREBASE_CREDENTIALS_FILE");
    }
}
