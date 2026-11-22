package com.cabinet.common.mail;

/** Sends e-mails. SMTP in the application ({@link SmtpEmailSender}); a recording fake in the tests. */
public interface EmailSender {

    void send(EmailMessage message);
}
