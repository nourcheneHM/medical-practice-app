package com.cabinet.billing.service;

import com.cabinet.billing.config.BillingProperties;
import com.cabinet.billing.stripe.PaymentProviderException;
import com.cabinet.billing.stripe.StripeGateway;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Read-only reconciliation of non-final Checkout attempts every 5 minutes (approved plan §9.5.1), on the scheduler
 * thread shared with the Phase 5 dispatcher. It only lists and retrieves sessions: it never creates or expires one, and
 * closes an attempt only under the rules of §9.5-§9.6. Disabled with {@code app.billing.sweep-enabled=false} (tests
 * drive {@link #runOnce()} themselves).
 */
@Component
public class CheckoutSweepJob {

    private static final Logger log = LoggerFactory.getLogger(CheckoutSweepJob.class);

    private final CheckoutService checkout;
    private final StripeGateway stripe;
    private final BillingProperties props;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public CheckoutSweepJob(CheckoutService checkout, StripeGateway stripe, BillingProperties props, JdbcTemplate jdbc,
                            Clock clock) {
        this.checkout = checkout;
        this.stripe = stripe;
        this.props = props;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The periodic run, on the scheduler thread (off when {@code app.billing.sweep-enabled=false}). */
    @Component
    @ConditionalOnProperty(prefix = "app.billing", name = "sweep-enabled", havingValue = "true",
            matchIfMissing = true)
    public static class Poller {

        private final CheckoutSweepJob job;

        public Poller(CheckoutSweepJob job) {
            this.job = job;
        }

        @Scheduled(fixedDelayString = "${app.billing.sweep-interval:PT5M}",
                initialDelayString = "${app.billing.sweep-interval:PT5M}")
        public void poll() {
            if (job.props.configured() && job.stripe.configured()) {
                job.runOnce();
            }
        }
    }

    public void runOnce() {
        List<UUID> due = jdbc.queryForList("""
                SELECT id FROM stripe_checkout_session
                 WHERE (status = 'CREATING' AND send_deadline <= ?) OR (status IN ('OPEN', 'EXPIRING') AND expires_at <= ?)
                 ORDER BY created_at LIMIT 200
                """, UUID.class, Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
        for (UUID id : due) {
            try {
                checkout.sweep(id);
            } catch (PaymentProviderException e) {
                log.debug("Sweep of checkout attempt {}: Stripe unavailable ({})", id, e.kind());
            } catch (RuntimeException e) {
                log.warn("Sweep of checkout attempt {} failed: {}", id, e.getClass().getSimpleName());
            }
        }
    }
}
