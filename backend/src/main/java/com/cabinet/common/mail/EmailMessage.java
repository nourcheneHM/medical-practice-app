package com.cabinet.common.mail;

/** A plain-text e-mail. */
public record EmailMessage(String to, String subject, String body) {
}
