package com.cabinet.user.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code app.bootstrap-admin.email/.password}: optional, no defaults. Never logged. */
@ConfigurationProperties(prefix = "app.bootstrap-admin")
public record BootstrapAdminProperties(String email, String password) {

    @Override
    public String toString() {
        return "BootstrapAdminProperties[configured=" + (email != null && !email.isBlank()) + "]";
    }
}
