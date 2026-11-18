package com.cabinet.support;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.common.mail.EmailSender;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fake e-mail sender: records messages instead of contacting SMTP (tests never depend on Mailpit). */
public class RecordingEmailSender implements EmailSender {

    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

    private final List<EmailMessage> sent = new CopyOnWriteArrayList<>();
    private volatile boolean failing;

    @Override
    public void send(EmailMessage message) {
        if (failing) {
            throw new IllegalStateException("simulated SMTP failure");
        }
        sent.add(message);
    }

    /** Makes every send fail (to prove that e-mail problems never affect the operation that triggered them). */
    public void setFailing(boolean failing) {
        this.failing = failing;
    }

    public List<EmailMessage> sentTo(String to) {
        return sent.stream().filter(m -> m.to().equalsIgnoreCase(to)).toList();
    }

    /** E-mails are sent asynchronously after commit: wait for the n-th message to this address. */
    public EmailMessage awaitNth(String to, int n) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            List<EmailMessage> messages = sentTo(to);
            if (messages.size() >= n) {
                return messages.get(n - 1);
            }
            sleep(20);
        }
        throw new AssertionError("No e-mail #" + n + " to " + to + " within 10 s (got " + sentTo(to).size() + ")");
    }

    public EmailMessage awaitFirst(String to) {
        return awaitNth(to, 1);
    }

    /** Gives a possible (wrong) asynchronous e-mail time to arrive, then returns the count. */
    public int countAfterSettling(String to) {
        sleep(400);
        return sentTo(to).size();
    }

    public static String tokenOf(EmailMessage message) {
        return extractToken(message.body()).orElseThrow(() -> new AssertionError("No token in e-mail body"));
    }

    public static Optional<String> extractToken(String body) {
        Matcher m = TOKEN.matcher(body);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
