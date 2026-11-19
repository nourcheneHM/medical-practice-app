package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Billing logs carry ids, statuses and error types only (approved plan §2.9, §12). */
class BillingLoggingIT extends BillingTestSupport {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger root;

    @BeforeEach
    void capture() {
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
    }

    @Test
    void noKeySecretWebhookBodyOrCardDataInLogs() throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        FakeStripe.Session s = stripe.session(sessionIdOf(lastAttempt(b.invoiceId())));
        stripe.pay(s.id);
        String event = completedEvent(stripe.session(s.id));
        webhook(event, "t=1,v1=bad").andExpect(status().isBadRequest());
        webhook(event).andExpect(status().isOk());
        pay(issued("20.000").invoiceId(), UUID.randomUUID().toString(), "CARD_TERMINAL", "1.000",
                "4242 4242 4242 4242").andExpect(status().isBadRequest());
        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
        assertThat(logs).contains("Stripe webhook");   // the outcome is logged...
        assertThat(logs)                                // ...but nothing sensitive
                .doesNotContain("sk_test_fake_key_for_automated_tests_only")
                .doesNotContain(WEBHOOK_SECRET)
                .doesNotContain("\"payment_status\"")
                .doesNotContain("4242 4242 4242 4242")
                .doesNotContain(b.profile().getLastName());
    }
}
