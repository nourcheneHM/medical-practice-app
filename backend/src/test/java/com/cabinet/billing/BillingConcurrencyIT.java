package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Global lock order (approved plan §17): desk payment, webhook, checkout, cancellation and sweep racing on the same
 * invoice never deadlock, never leave two non-final attempts, and always end with a consistent balance.
 */
class BillingConcurrencyIT extends BillingTestSupport {

    private static final int ROUNDS = 5;

    private long deadlocks() {
        jdbc.execute("select pg_stat_clear_snapshot()");
        return jdbc.queryForObject("select deadlocks from pg_stat_database where datname = current_database()",
                Long.class);
    }

    private long settledDeadlocks() throws InterruptedException {
        long previous;
        long current = deadlocks();
        do {
            previous = current;
            Thread.sleep(1200);
            current = deadlocks();
        } while (current != previous);
        return current;
    }

    private List<Integer> race(List<Callable<Integer>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> c : calls) {
            futures.add(pool.submit(() -> {
                go.await();
                return c.call();
            }));
        }
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return statuses;
    }

    private static int code(MvcResult r) {
        return r.getResponse().getStatus();
    }

    private void assertConsistent(UUID invoiceId) {
        assertThat(count("SELECT count(*) FROM stripe_checkout_session WHERE invoice_id = ? "
                + "AND status IN ('CREATING', 'OPEN', 'EXPIRING')", invoiceId)).isLessThanOrEqualTo(1);
        long valid = jdbc.queryForObject("SELECT COALESCE(sum(p.amount), 0) FROM payment p WHERE p.invoice_id = ? "
                + "AND NOT EXISTS (SELECT 1 FROM payment_correction c WHERE c.payment_id = p.id)", Long.class, invoiceId);
        assertThat(paidTotal(invoiceId)).isEqualTo(valid);
        String status = invoiceStatus(invoiceId);
        if (status.equals("PAID")) {
            assertThat(valid).isEqualTo(50_000);
        }
        if (status.equals("CANCELLED")) {
            assertThat(valid).isZero();
        }
    }

    @Test
    void unpaidOpenSessionRacingWithDeskPaymentCheckoutCancellationWebhookAndSweep() throws Exception {
        long before = settledDeadlocks();
        for (int round = 0; round < ROUNDS; round++) {
            Billed b = issued("50.000");
            checkout(b).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            FakeStripe.Session s = stripe.session(sessionIdOf(lastAttempt(b.invoiceId())));
            String expired = expiredEvent(s);
            List<Integer> statuses = race(List.of(
                    () -> code(pay(b.invoiceId(), "CASH", "50.000").andReturn()),
                    () -> code(checkout(b).andReturn()),
                    () -> code(cancel(b.invoiceId()).andReturn()),
                    () -> code(webhook(expired).andReturn()),
                    () -> {
                        sweep();
                        return 200;
                    }));
            assertThat(statuses).as(statuses.toString()).allMatch(s2 -> s2 == 200 || s2 == 201 || s2 == 409);
            assertConsistent(b.invoiceId());
        }
        assertThat(settledDeadlocks()).as("no deadlock broken by PostgreSQL").isEqualTo(before);
    }

    @Test
    void paidSessionRacingWithDeskPaymentCancellationAndItsWebhookIsCreditedOnce() throws Exception {
        long before = settledDeadlocks();
        for (int round = 0; round < ROUNDS; round++) {
            Billed b = issued("50.000");
            checkout(b).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            String sessionId = sessionIdOf(lastAttempt(b.invoiceId()));
            stripe.pay(sessionId);
            String completed = completedEvent(stripe.session(sessionId));
            List<Integer> statuses = race(List.of(
                    () -> code(pay(b.invoiceId(), "CASH", "50.000").andReturn()),
                    () -> code(webhook(completed).andReturn()),
                    () -> code(cancel(b.invoiceId()).andReturn()),
                    () -> code(checkout(b).andReturn()),
                    () -> code(webhook(completed).andReturn())));
            assertThat(statuses).as(statuses.toString()).allMatch(s2 -> s2 == 200 || s2 == 201 || s2 == 409);
            assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
            assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId())).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ? AND method = 'STRIPE_CHECKOUT'",
                    b.invoiceId())).isEqualTo(1);
            assertConsistent(b.invoiceId());
        }
        assertThat(settledDeadlocks()).as("no deadlock broken by PostgreSQL").isEqualTo(before);
    }
}
