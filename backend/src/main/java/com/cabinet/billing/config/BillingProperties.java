package com.cabinet.billing.config;

import com.cabinet.billing.domain.Money;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.billing.*} (approved plan §3, §9.10). Validated when the application starts:
 * <ul>
 *   <li>{@code currency} ({@code APP_BILLING_CURRENCY}): no default. Empty = billing not configured (billing endpoints
 *       answer 503 {@code BILLING_NOT_CONFIGURED}); anything other than {@code TND} stops startup in this phase.</li>
 *   <li>{@code stripe.secret-key} ({@code STRIPE_SECRET_KEY}): optional; when set it must be a <b>test</b> key
 *       ({@code sk_test_…} or {@code rk_test_…}), otherwise startup fails. Live mode is impossible by configuration.</li>
 *   <li>{@code stripe.webhook-secret} ({@code STRIPE_WEBHOOK_SECRET}): signing secret of the webhook endpoint.</li>
 * </ul>
 * Without Stripe keys, desk payments still work on invoices without online attempts; online payment answers 503.
 */
@ConfigurationProperties(prefix = "app.billing")
public record BillingProperties(String currency,
                                @DefaultValue Stripe stripe,
                                @DefaultValue("true") boolean sweepEnabled,
                                @DefaultValue("PT5M") Duration sweepInterval) {

    public BillingProperties {
        currency = currency == null ? "" : currency.strip();
        if (!currency.isEmpty() && !Money.TND.equals(currency)) {
            throw new IllegalStateException("APP_BILLING_CURRENCY must be TND in this phase (got '" + currency
                    + "'). Leave it empty to disable billing.");
        }
        if (stripe == null) {
            stripe = new Stripe(null, null);
        }
    }

    /** @param secretKey     test-mode secret or restricted key, never logged
     *  @param webhookSecret webhook signing secret ({@code whsec_…}), never logged */
    public record Stripe(String secretKey, String webhookSecret) {

        public Stripe {
            secretKey = blankToNull(secretKey);
            webhookSecret = blankToNull(webhookSecret);
            if (secretKey != null && !(secretKey.startsWith("sk_test_") || secretKey.startsWith("rk_test_"))) {
                throw new IllegalStateException("STRIPE_SECRET_KEY must be a Stripe TEST key (sk_test_… or "
                        + "rk_test_…): live mode is not allowed in this phase.");
            }
        }

        @Override
        public String toString() {
            return "Stripe[secretKey=" + (secretKey == null ? "<unset>" : "<set>") + ", webhookSecret="
                    + (webhookSecret == null ? "<unset>" : "<set>") + "]";
        }
    }

    public boolean configured() {
        return !currency.isEmpty();
    }

    public boolean stripeConfigured() {
        return configured() && stripe.secretKey() != null && stripe.webhookSecret() != null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
