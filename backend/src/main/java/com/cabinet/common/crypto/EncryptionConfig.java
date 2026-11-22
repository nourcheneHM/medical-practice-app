package com.cabinet.common.crypto;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds and validates the keyring at startup: an invalid configuration stops the application. */
@Configuration
public class EncryptionConfig {

    @Bean
    public Keyring keyring(EncryptionProperties props) {
        return Keyring.from(props);
    }

    @Bean
    public FieldEncryptor fieldEncryptor(Keyring keyring) {
        return new FieldEncryptor(keyring);
    }
}
