package com.cabinet.common.validation;

/** Masked e-mail for minimal admin views: first character, "***", full domain (amira@gmail.com → a***@gmail.com). */
public final class EmailMasking {

    private EmailMasking() {
    }

    public static String mask(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        int at = email.lastIndexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
