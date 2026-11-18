package com.cabinet.auth.phone;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.firebase.credentials-file}: path to the Firebase service-account JSON (kept in the git-ignored
 * {@code secrets/} folder, mounted read-only in Docker). Empty means "not configured".
 */
@ConfigurationProperties(prefix = "app.firebase")
public record FirebaseProperties(String credentialsFile) {

    public boolean configured() {
        return credentialsFile != null && !credentialsFile.isBlank();
    }
}
