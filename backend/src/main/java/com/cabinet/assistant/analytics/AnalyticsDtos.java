package com.cabinet.assistant.analytics;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Statistics assistant: the model (or the keyword rules) only chooses one predefined function and a period; the figures
 * come from fixed queries on the aggregated reporting views. No free text from the model reaches the answer: the screen
 * writes the sentence from these figures, in the user's language.
 */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    public record AnalyticsQuestion(@NotBlank @Size(max = 500) String question,
                                    @Pattern(regexp = "(?i)fr|en|de") String language) {
    }

    /** The predefined, read-only functions. REVENUE is for the administrator only. */
    public enum Function {
        APPOINTMENTS, NO_SHOW_RATE, CANCELLATIONS, OCCUPANCY, LEAD_TIME, REVENUE
    }

    public enum PeriodKey {
        THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, LAST_3_MONTHS, LAST_6_MONTHS, THIS_YEAR, LAST_12_MONTHS
    }

    /** How the figures are split: by month, by ISO weekday (1 = Monday), by week, or by appointment status. */
    public enum Breakdown {
        MONTH, WEEKDAY, WEEK, STATUS
    }

    /** How the question was understood: by the language model, or by the keyword rules (model off or unavailable). */
    public enum Method {
        MODEL, RULES
    }

    public record Intent(Function function, PeriodKey period, Breakdown breakdown) {
    }

    public record AnalyticsPeriod(PeriodKey key, LocalDate from, LocalDate to) {
    }

    /**
     * @param scope    MY_PRACTICE (administrator: every doctor) or ME (a doctor: their own figures only)
     * @param unit     unit of the values: COUNT, PERCENT (0–1), MINUTES, HOURS, TND (decimal string)
     * @param summary  headline figures, e.g. rate, noShow, completed (numbers, or TND strings)
     * @param series   one point per label (label = YYYY-MM, YYYY-MM-DD of a week's Monday, 1–7, or a status)
     * @param refused  set when the function is not allowed for the caller (e.g. REVENUE for a doctor)
     */
    public record AnalyticsAnswer(Function function, Breakdown breakdown, AnalyticsPeriod period, String scope, String unit,
                                  Map<String, Object> summary, List<Point> series, Method method, String refused) {
    }

    /** @param value  the main value; @param extra other values of the point (e.g. paid and outstanding amounts) */
    public record Point(String label, Object value, Map<String, Object> extra) {
    }
}
