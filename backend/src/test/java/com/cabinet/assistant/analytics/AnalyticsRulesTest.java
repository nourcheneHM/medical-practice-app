package com.cabinet.assistant.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.assistant.analytics.AnalyticsDtos.AnalyticsPeriod;
import com.cabinet.assistant.analytics.AnalyticsDtos.Breakdown;
import com.cabinet.assistant.analytics.AnalyticsDtos.Function;
import com.cabinet.assistant.analytics.AnalyticsDtos.Intent;
import com.cabinet.assistant.analytics.AnalyticsDtos.PeriodKey;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Statistics assistant rules that need no database and no model: intent reading, periods, rounding (G-33). */
class AnalyticsRulesTest {

    @Test
    void keywordRulesUnderstandFrenchEnglishAndGerman() {
        assertThat(IntentReader.byRules("Quel a été mon taux d'absence le mois dernier, par jour de la semaine ?"))
                .isEqualTo(new Intent(Function.NO_SHOW_RATE, PeriodKey.LAST_MONTH, Breakdown.WEEKDAY));
        assertThat(IntentReader.byRules("What was my no-show rate last month, by weekday?"))
                .isEqualTo(new Intent(Function.NO_SHOW_RATE, PeriodKey.LAST_MONTH, Breakdown.WEEKDAY));
        assertThat(IntentReader.byRules("Wie hoch war meine Ausfallquote letzten Monat, nach Wochentag?"))
                .isEqualTo(new Intent(Function.NO_SHOW_RATE, PeriodKey.LAST_MONTH, Breakdown.WEEKDAY));
        assertThat(IntentReader.byRules("Quels jours ont le plus d'annulations ?").function()).isEqualTo(Function.CANCELLATIONS);
        assertThat(IntentReader.byRules("Quels jours ont le plus d'annulations ?").breakdown()).isEqualTo(Breakdown.WEEKDAY);
        assertThat(IntentReader.byRules("An welchen Wochentagen gibt es die meisten Absagen?"))
                .isEqualTo(new Intent(Function.CANCELLATIONS, PeriodKey.LAST_3_MONTHS, Breakdown.WEEKDAY));
        assertThat(IntentReader.byRules("Wie hoch war die Nichterscheinensquote der Praxis diesen Monat?").function())
                .isEqualTo(Function.NO_SHOW_RATE);
        assertThat(IntentReader.byRules("Quel est le chiffre d'affaires des 3 derniers mois ?").function()).isEqualTo(Function.REVENUE);
        assertThat(IntentReader.byRules("Wie ist die Auslastung meines Kalenders?").function()).isEqualTo(Function.OCCUPANCY);
        assertThat(IntentReader.byRules("How far in advance do my patients book?").function()).isEqualTo(Function.LEAD_TIME);
        assertThat(IntentReader.byRules("Combien de rendez-vous ai-je eus ce mois-ci ?"))
                .isEqualTo(new Intent(Function.APPOINTMENTS, PeriodKey.THIS_MONTH, Breakdown.STATUS));
    }

    @Test
    void modelAnswersOutsideTheClosedListsAreRejected() {
        assertThat(IntentReader.parse("{\"function\":\"NO_SHOW_RATE\",\"period\":\"LAST_MONTH\",\"breakdown\":\"WEEKDAY\"}"))
                .contains(new Intent(Function.NO_SHOW_RATE, PeriodKey.LAST_MONTH, Breakdown.WEEKDAY));
        // An invented function, free SQL or anything else is not an intent: the keyword rules take over.
        assertThat(IntentReader.parse("{\"function\":\"DROP TABLE patient\"}")).isEmpty();
        assertThat(IntentReader.parse("{\"function\":null}")).isEmpty();
        assertThat(IntentReader.parse("not json")).isEmpty();
        // An unknown period falls back to the default, never to something the caller invented.
        assertThat(IntentReader.parse("{\"function\":\"APPOINTMENTS\",\"period\":\"SINCE_1900\"}").orElseThrow().period())
                .isEqualTo(PeriodKey.LAST_3_MONTHS);
    }

    @Test
    void breakdownsAreLimitedToTheOnesEachFunctionHas() {
        assertThat(IntentReader.withDefaults(new Intent(Function.OCCUPANCY, PeriodKey.THIS_MONTH, Breakdown.WEEKDAY), "").breakdown())
                .isEqualTo(Breakdown.WEEK);
        assertThat(IntentReader.withDefaults(new Intent(Function.REVENUE, PeriodKey.THIS_YEAR, Breakdown.STATUS), "").breakdown())
                .isEqualTo(Breakdown.MONTH);
        assertThat(IntentReader.withDefaults(new Intent(Function.NO_SHOW_RATE, PeriodKey.THIS_YEAR, Breakdown.STATUS), "").breakdown())
                .isEqualTo(Breakdown.MONTH);
    }

    @Test
    void periodsAreTunisCalendarPeriods() {
        LocalDate wednesday = LocalDate.of(2026, 11, 25);
        assertThat(AnalyticsService.period(PeriodKey.THIS_WEEK, wednesday))
                .isEqualTo(new AnalyticsPeriod(PeriodKey.THIS_WEEK, LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29)));
        assertThat(AnalyticsService.period(PeriodKey.LAST_MONTH, wednesday))
                .isEqualTo(new AnalyticsPeriod(PeriodKey.LAST_MONTH, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)));
        assertThat(AnalyticsService.period(PeriodKey.LAST_3_MONTHS, wednesday).from()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(AnalyticsService.period(PeriodKey.THIS_YEAR, wednesday).from()).isEqualTo(LocalDate.of(2026, 1, 1));
    }

    @Test
    void ratesAndAmountsAreExact() {
        assertThat(AnalyticsService.rate(1, 3)).isEqualByComparingTo(new BigDecimal("0.3333"));
        assertThat(AnalyticsService.rate(0, 0)).isNull();
        assertThat(AnalyticsService.tnd(120_500)).isEqualTo("120.500");
        assertThat(AnalyticsService.tnd(5)).isEqualTo("0.005");
    }
}
