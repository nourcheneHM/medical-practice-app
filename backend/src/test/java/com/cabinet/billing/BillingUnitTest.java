package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.billing.config.BillingProperties;
import com.cabinet.billing.stripe.PaymentProviderException.Kind;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.stripe.exception.ApiConnectionException;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.RateLimitException;
import com.stripe.net.HttpHeaders;
import com.stripe.net.StripeResponse;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Billing rules that need no database: configuration, card-number guard, CSV escaping, Stripe error mapping. */
class BillingUnitTest {

    // ---------------------------------------------------------------- configuration (plan §3, §9.10)

    @Test
    void currencyMustBeTndOrEmpty() {
        assertThat(new BillingProperties("TND", null, true, Duration.ofMinutes(5)).configured()).isTrue();
        assertThat(new BillingProperties("", null, true, Duration.ofMinutes(5)).configured()).isFalse();
        assertThat(new BillingProperties(null, null, true, Duration.ofMinutes(5)).configured()).isFalse();
        assertThatThrownBy(() -> new BillingProperties("EUR", null, true, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("TND");
    }

    @Test
    void liveStripeKeysStopStartup() {
        assertThatThrownBy(() -> new BillingProperties.Stripe("sk_live_abc", "whsec_x"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("TEST");
        assertThatThrownBy(() -> new BillingProperties.Stripe("rk_live_abc", "whsec_x"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(new BillingProperties.Stripe("sk_test_abc", "whsec_x").secretKey()).isEqualTo("sk_test_abc");
        assertThat(new BillingProperties.Stripe("rk_test_abc", null).secretKey()).isEqualTo("rk_test_abc");
        BillingProperties noKeys = new BillingProperties("TND", new BillingProperties.Stripe(" ", ""), true,
                Duration.ofMinutes(5));
        assertThat(noKeys.configured()).isTrue();
        assertThat(noKeys.stripeConfigured()).isFalse();
        assertThat(new BillingProperties.Stripe("sk_test_VALUE123", "whsec_VALUE456").toString())
                .doesNotContain("VALUE123").doesNotContain("VALUE456").contains("<set>");
    }

    // ---------------------------------------------------------------- card numbers in references (plan §7)

    @Test
    void referencesThatLookLikeCardNumbersAreRefused() throws Throwable {
        Method clean = Class.forName("com.cabinet.billing.service.DeskPaymentService")
                .getDeclaredMethod("cleanReference", String.class);
        clean.setAccessible(true);
        for (String card : List.of("4242424242424242", "4242 4242 4242 4242", "chèque 4000-0566-5566-5556 x",
                "378282246310005")) {
            assertThatThrownBy(() -> invoke(clean, card)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CARD_NUMBER_NOT_ALLOWED));
        }
        assertThat(invoke(clean, "Chèque n° 0012345")).isEqualTo("Chèque n° 0012345");
        assertThat(invoke(clean, "4242424242424241")).isEqualTo("4242424242424241");   // fails Luhn
        assertThat(invoke(clean, "VIR-2026-11-19-000123")).isEqualTo("VIR-2026-11-19-000123");
        assertThat(invoke(clean, "  ")).isNull();
    }

    private static Object invoke(Method m, String value) throws Throwable {
        try {
            return m.invoke(null, value);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // ---------------------------------------------------------------- CSV (plan §11)

    @Test
    void csvCellsAreQuotedAndFormulaSafe() throws Exception {
        Method cell = Class.forName("com.cabinet.billing.service.BillingExportService")
                .getDeclaredMethod("cell", String.class);
        cell.setAccessible(true);
        assertThat(cell.invoke(null, "=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(cell.invoke(null, "+1")).isEqualTo("'+1");
        assertThat(cell.invoke(null, "-1")).isEqualTo("'-1");
        assertThat(cell.invoke(null, "@SUM")).isEqualTo("'@SUM");
        assertThat(cell.invoke(null, "\tx")).isEqualTo("'\tx");
        assertThat(cell.invoke(null, "a;b")).isEqualTo("\"a;b\"");
        assertThat(cell.invoke(null, "120.000")).isEqualTo("120.000");
        assertThat(cell.invoke(null, (Object) null)).isEqualTo("");
    }

    // ---------------------------------------------------------------- Stripe SDK mapping (plan §9.4)

    @Test
    void sdkErrorsAreClassifiedConservatively() throws Exception {
        Method classify = Class.forName("com.cabinet.billing.stripe.StripeSdkGateway")
                .getDeclaredMethod("classify", com.stripe.exception.StripeException.class);
        classify.setAccessible(true);
        assertThat(classify.invoke(null, new ApiConnectionException("timeout"))).isEqualTo(Kind.NO_RESPONSE);
        assertThat(classify.invoke(null, new IdempotencyException("other params", "req", "idempotency_error", 400)))
                .isEqualTo(Kind.CONFLICT);
        assertThat(classify.invoke(null, new InvalidRequestException("bad", "expires_at", "req", "code", 400, null)))
                .isEqualTo(Kind.DEFINITE_REJECTION);
        assertThat(classify.invoke(null, new InvalidRequestException("busy", null, "req", "code", 409, null)))
                .isEqualTo(Kind.CONFLICT);
        assertThat(classify.invoke(null, new RateLimitException("slow", null, "req", "code", 429, null)))
                .isEqualTo(Kind.RATE_LIMITED);
        assertThat(classify.invoke(null, new com.stripe.exception.ApiException("boom", "req", "code", 500, null)))
                .isEqualTo(Kind.SERVER_ERROR);
    }

    @Test
    void stripeTimeComesFromTheDateHeaderOnly() throws Exception {
        Method date = Class.forName("com.cabinet.billing.stripe.StripeSdkGateway")
                .getDeclaredMethod("date", StripeResponse.class);
        date.setAccessible(true);
        StripeResponse withDate = new StripeResponse(200,
                HttpHeaders.of(Map.of("Date", List.of("Thu, 19 Nov 2026 10:15:30 GMT"))), "{}");
        assertThat(date.invoke(null, withDate)).isEqualTo(Instant.parse("2026-11-19T10:15:30Z"));
        assertThat(date.invoke(null, new StripeResponse(200, HttpHeaders.of(Map.of()), "{}"))).isNull();
        assertThat(date.invoke(null, new StripeResponse(200,
                HttpHeaders.of(Map.of("Date", List.of("not a date"))), "{}"))).isNull();
        assertThat(date.invoke(null, (Object) null)).isNull();
    }
}
