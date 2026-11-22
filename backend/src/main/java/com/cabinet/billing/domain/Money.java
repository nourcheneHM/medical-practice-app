package com.cabinet.billing.domain;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Exact money (approved plan §2-§3). TND amounts are {@code long} millimes (3 decimals), USD amounts {@code long}
 * cents. Text goes through {@link BigDecimal} with exact scale; nothing is ever rounded and no floating point is used.
 * Stripe is charged with the same numerical amount in USD ({@link #NOMINAL_1_TO_1}): {@code cents = millimes / 10},
 * allowed only when the amount is an exact number of cents.
 */
public final class Money {

    public static final String TND = "TND";
    public static final String USD = "USD";
    public static final String NOMINAL_1_TO_1 = "NOMINAL_1_TO_1";
    /** Stripe's 0.50 USD minimum, as millimes under the nominal mapping. */
    public static final long STRIPE_MINIMUM_MILLIMES = 500;
    /** Largest accepted amount: 999 999.999 TND. */
    public static final long MAX_MILLIMES = 999_999_999L;

    private static final Pattern TND_TEXT = Pattern.compile("[0-9]{1,6}(\\.[0-9]{1,3})?");

    private Money() {
    }

    /**
     * Parses a positive TND amount such as {@code "120.000"}, {@code "120"} or {@code "0.5"}: at most 3 decimals, no
     * sign, no exponent. Anything else is 400 {@code INVALID_AMOUNT} on {@code field}.
     */
    public static long parseTnd(String text, String field) {
        if (text == null || !TND_TEXT.matcher(text.strip()).matches()) {
            throw invalid(field, "must be a positive TND amount with at most 3 decimals, e.g. \"120.000\"");
        }
        long millimes = new BigDecimal(text.strip()).movePointRight(3).longValueExact();
        if (millimes <= 0 || millimes > MAX_MILLIMES) {
            throw invalid(field, "must be between 0.001 and 999999.999 TND");
        }
        return millimes;
    }

    /** {@code 120000 -> "120.000"} (JSON, CSV). */
    public static String formatTnd(long millimes) {
        return BigDecimal.valueOf(millimes, 3).toPlainString();
    }

    /** {@code 12000 -> "120.00"} (JSON, CSV). */
    public static String formatUsd(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    /** French display used on PDFs: {@code 1234500 -> "1 234,500 TND"} (narrow grouping with a plain space). */
    public static String displayTnd(long millimes) {
        String plain = formatTnd(Math.abs(millimes));
        int dot = plain.indexOf('.');
        StringBuilder integer = new StringBuilder(plain.substring(0, dot));
        for (int i = integer.length() - 3; i > 0; i -= 3) {
            integer.insert(i, ' ');
        }
        return (millimes < 0 ? "-" : "") + integer + "," + plain.substring(dot + 1) + " TND";
    }

    public static boolean isCentExact(long millimes) {
        return millimes % 10 == 0;
    }

    /** Nominal 1:1 mapping; refuses (never rounds) an amount that is not an exact number of cents. */
    public static long toCents(long millimes) {
        if (!isCentExact(millimes)) {
            throw new IllegalArgumentException("Amount is not an exact number of cents");
        }
        return millimes / 10;
    }

    public static long centsToMillimes(long cents) {
        return Math.multiplyExact(cents, 10L);
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_AMOUNT, "Invalid amount.",
                List.of(Map.of("field", field, "message", message)));
    }
}
