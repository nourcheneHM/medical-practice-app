package com.cabinet.auth.phone;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the phone-verification provider at startup:
 * <ul>
 *   <li>no credentials file configured: the application starts with a warning and the endpoint answers 503;</li>
 *   <li>a file is configured but cannot be read or parsed: startup fails (a misconfiguration must be visible);</li>
 *   <li>otherwise: Firebase. The project id is read from the service-account file.</li>
 * </ul>
 */
@Configuration
public class PhoneVerificationConfig {

    private static final Logger log = LoggerFactory.getLogger(PhoneVerificationConfig.class);
    private static final String APP_NAME = "cabinet-backend";

    @Bean
    public PhoneVerificationProvider phoneVerificationProvider(FirebaseProperties props) {
        if (!props.configured()) {
            log.warn("Firebase credentials are not configured (APP_FIREBASE_CREDENTIALS_FILE): "
                    + "phone verification will answer 503 PHONE_VERIFICATION_UNAVAILABLE");
            return idToken -> {
                throw new PhoneVerificationException.Unavailable();
            };
        }
        return new FirebasePhoneVerificationProvider(FirebaseAuth.getInstance(firebaseApp(props.credentialsFile())));
    }

    private static FirebaseApp firebaseApp(String credentialsFile) {
        for (FirebaseApp app : FirebaseApp.getApps()) {
            if (APP_NAME.equals(app.getName())) {
                return app;   // context restarted in the same JVM (tests)
            }
        }
        Path path = Path.of(credentialsFile);
        try (InputStream in = Files.newInputStream(path)) {
            GoogleCredentials credentials = GoogleCredentials.fromStream(in);
            String projectId = credentials instanceof ServiceAccountCredentials account ? account.getProjectId() : null;
            if (projectId == null || projectId.isBlank()) {
                throw new IllegalStateException("not a service-account key with a project_id");
            }
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(credentials)
                    .setProjectId(projectId)   // ID tokens must have this project as audience
                    .build();
            FirebaseApp app = FirebaseApp.initializeApp(options, APP_NAME);
            log.info("Phone verification: Firebase configured (project {})", projectId);
            return app;
        } catch (IOException | RuntimeException e) {
            // The message names the configured path only, never the file content.
            throw new IllegalStateException("Cannot read the Firebase credentials file configured in "
                    + "APP_FIREBASE_CREDENTIALS_FILE (" + path.toAbsolutePath() + "): " + e.getClass().getSimpleName(),
                    e);
        }
    }
}
