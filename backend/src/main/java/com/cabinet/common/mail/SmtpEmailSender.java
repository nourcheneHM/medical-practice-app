package com.cabinet.common.mail;

import com.cabinet.common.config.AppProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Spring Mail / SMTP implementation (Mailpit in development). */
@Component
public class SmtpEmailSender implements EmailSender {

    @Autowired
    private JavaMailSender mailSender;
    @Autowired
    private AppProperties props;

    private String from;

    @PostConstruct
    void init() {
        this.from = props.mail().from();
    }

    @Override
    public void send(EmailMessage message) {
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(message.to());
        mail.setSubject(message.subject());
        mail.setText(message.body());
        mailSender.send(mail);
    }
}
