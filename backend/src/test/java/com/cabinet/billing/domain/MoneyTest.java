package com.cabinet.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Exact money (approved plan §2-§3): millimes, cents, nominal 1:1, no rounding, no floating point. */
class MoneyTest {

    @Test
    void parsesTndWithUpToThreeDecimals() {
        assertThat(Money.parseTnd("120.000", "amount")).isEqualTo(120_000);
        assertThat(Money.parseTnd("120", "amount")).isEqualTo(120_000);
        assertThat(Money.parseTnd("0.5", "amount")).isEqualTo(500);
        assertThat(Money.parseTnd("0.001", "amount")).isEqualTo(1);
        assertThat(Money.parseTnd(" 45.125 ", "amount")).isEqualTo(45_125);
        assertThat(Money.parseTnd("999999.999", "amount")).isEqualTo(Money.MAX_MILLIMES);
    }

    @ParameterizedTest
    @ValueSource(strings = {"120.0001", "-1", "0", "0.000", "1e3", "12,5", "", "abc", "1000000", "+5", ".5", "5."})
    void refusesAnythingElseWithInvalidAmount(String text) {
        assertThatThrownBy(() -> Money.parseTnd(text, "amount"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.INVALID_AMOUNT);
                    assertThat(e.getStatus().value()).isEqualTo(400);
                });
    }

    @Test
    void formatsWithExactScale() {
        assertThat(Money.formatTnd(120_000)).isEqualTo("120.000");
        assertThat(Money.formatTnd(5)).isEqualTo("0.005");
        assertThat(Money.formatUsd(12_000)).isEqualTo("120.00");
        assertThat(Money.formatUsd(50)).isEqualTo("0.50");
        assertThat(Money.displayTnd(1_234_500)).isEqualTo("1 234,500 TND");
        assertThat(Money.displayTnd(120_000)).isEqualTo("120,000 TND");
    }

    @Test
    void nominalMappingOnlyWhenCentExact() {
        assertThat(Money.toCents(120_000)).isEqualTo(12_000);       // 120.000 TND -> 120.00 USD
        assertThat(Money.toCents(500)).isEqualTo(50);
        assertThat(Money.isCentExact(120_005)).isFalse();
        assertThatThrownBy(() -> Money.toCents(120_005)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Money.centsToMillimes(12_000)).isEqualTo(120_000);
    }

    /** No float/double in any billing class (DTOs, rows, services, PDFs, Stripe). */
    @Test
    void noFloatingPointInBillingAmounts() throws IOException, URISyntaxException, ClassNotFoundException {
        Path root = Path.of(Money.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> classes;
        try (Stream<Path> files = Files.walk(root.resolve("com/cabinet/billing"))) {
            classes = files.filter(p -> p.toString().endsWith(".class"))
                    .map(p -> root.relativize(p).toString().replace('\\', '/').replace('/', '.').replace(".class", ""))
                    .toList();
        }
        assertThat(classes).hasSizeGreaterThan(20);
        for (String name : classes) {
            Class<?> type = Class.forName(name);
            if (name.contains("BillingPdfService")) {
                continue;   // page coordinates (points) only, never amounts
            }
            for (Field f : type.getDeclaredFields()) {
                assertThat(f.getType()).as(name + "." + f.getName())
                        .isNotIn(double.class, float.class, Double.class, Float.class);
            }
            if (type.isRecord()) {
                for (RecordComponent c : type.getRecordComponents()) {
                    assertThat(c.getType()).as(name + "." + c.getName())
                            .isNotIn(double.class, float.class, Double.class, Float.class);
                }
            }
        }
    }
}
