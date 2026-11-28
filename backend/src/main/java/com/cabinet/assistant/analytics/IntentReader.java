package com.cabinet.assistant.analytics;

import com.cabinet.assistant.AssistantProperties;
import com.cabinet.assistant.analytics.AnalyticsDtos.Breakdown;
import com.cabinet.assistant.analytics.AnalyticsDtos.Function;
import com.cabinet.assistant.analytics.AnalyticsDtos.Intent;
import com.cabinet.assistant.analytics.AnalyticsDtos.Method;
import com.cabinet.assistant.analytics.AnalyticsDtos.PeriodKey;
import com.cabinet.assistant.llm.AssistantUnavailableException;
import com.cabinet.assistant.llm.LlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Reads what a statistics question asks for: one function, one period, one breakdown, each from a closed list. The
 * language model is tried first (when enabled); anything it answers outside the lists is rejected, and the keyword rules
 * (French, English, German) take over. The question itself is never turned into a query.
 */
@Component
public class IntentReader {

    private static final Logger log = LoggerFactory.getLogger(IntentReader.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private LlmClient llm;
    @Autowired
    private AssistantProperties props;

    public record Read(Intent intent, Method method) {
    }

    public Read read(String question) {
        if (props.analyticsUseModel()) {
            try {
                Optional<Intent> byModel = parse(llm.chatJson(SYSTEM_PROMPT, question));
                if (byModel.isPresent()) {
                    return new Read(withDefaults(byModel.get(), question), Method.MODEL);
                }
            } catch (AssistantUnavailableException e) {
                log.info("Model unavailable for a statistics question; keyword rules used instead");
            }
        }
        return new Read(byRules(question), Method.RULES);
    }

    static final String SYSTEM_PROMPT = """
            You classify a question about the statistics of a medical practice. The question may be in French, English or
            German. Answer with ONE JSON object and nothing else:
            {"function": F, "period": P, "breakdown": B}
            F, one of:
              APPOINTMENTS   number of appointments (rendez-vous, Termine)
              NO_SHOW_RATE   no-shows / patients who did not come (absences, absents, "lapins"; nicht erschienen,
                             Nichterscheinen, Ausfallquote)
              CANCELLATIONS  cancelled appointments (annulations, annulés; Absagen, abgesagt, Stornierungen, storniert)
              OCCUPANCY      how full the agenda is / occupancy / utilisation / workload
              LEAD_TIME      how far in advance patients book / booking delay
              REVENUE        revenue / turnover / income / invoiced / paid / unpaid amounts / money
            P, one of: THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, LAST_3_MONTHS, LAST_6_MONTHS, THIS_YEAR, LAST_12_MONTHS
              (no period mentioned: LAST_3_MONTHS)
            B, one of: MONTH, WEEKDAY, WEEK, STATUS, or null when the question does not ask for a split
              ("by weekday" / "par jour de la semaine" / "nach Wochentag" = WEEKDAY; "per month" = MONTH; "per week" = WEEK;
               "by status" = STATUS)
            If the question is not about these statistics, answer {"function": null}.
            """;

    static Optional<Intent> parse(String json) {
        try {
            JsonNode node = JSON.readTree(json);
            Function function = enumOf(Function.class, node.path("function").asText(null));
            if (function == null) {
                return Optional.empty();
            }
            PeriodKey period = enumOf(PeriodKey.class, node.path("period").asText(null));
            Breakdown breakdown = enumOf(Breakdown.class, node.path("breakdown").asText(null));
            return Optional.of(new Intent(function, period == null ? PeriodKey.LAST_3_MONTHS : period, breakdown));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        String v = value.strip().toUpperCase(Locale.ROOT);
        return Arrays.stream(type.getEnumConstants()).filter(c -> c.name().equals(v)).findFirst().orElse(null);
    }

    /** The breakdown asked for, else the one that suits the function and the period. */
    static Intent withDefaults(Intent intent, String question) {
        Breakdown asked = intent.breakdown() != null ? intent.breakdown() : breakdownByRules(normalize(question));
        Breakdown b = asked != null ? asked : switch (intent.function()) {
            case OCCUPANCY -> Breakdown.WEEK;
            case APPOINTMENTS -> shortPeriod(intent.period()) ? Breakdown.STATUS : Breakdown.MONTH;
            case NO_SHOW_RATE, CANCELLATIONS -> shortPeriod(intent.period()) ? Breakdown.WEEKDAY : Breakdown.MONTH;
            case LEAD_TIME, REVENUE -> Breakdown.MONTH;
        };
        // Not every split exists for every function.
        if (intent.function() == Function.OCCUPANCY) {
            b = Breakdown.WEEK;
        } else if (intent.function() == Function.LEAD_TIME || intent.function() == Function.REVENUE) {
            b = Breakdown.MONTH;
        } else if (b == Breakdown.WEEK) {
            b = Breakdown.MONTH;
        } else if (b == Breakdown.STATUS && intent.function() != Function.APPOINTMENTS) {
            b = Breakdown.MONTH;
        }
        return new Intent(intent.function(), intent.period(), b);
    }

    private static boolean shortPeriod(PeriodKey p) {
        return p == PeriodKey.THIS_WEEK || p == PeriodKey.LAST_WEEK || p == PeriodKey.THIS_MONTH || p == PeriodKey.LAST_MONTH;
    }

    // ---------------------------------------------------------------- keyword rules (fallback)

    static Intent byRules(String question) {
        String q = normalize(question);
        Function f;
        if (has(q, "revenu", "chiffre d'affaires", "ca ", "recette", "encaiss", "factur", "impaye", "revenue", "income",
                "turnover", "invoic", "unpaid", "money", "umsatz", "einnahm", "rechnung", "unbezahlt", "erlos")) {
            f = Function.REVENUE;
        } else if (has(q, "absen", "no-show", "no show", "noshow", "pas venu", "lapin", "did not come", "didn't come",
                "missed", "nicht erschien", "nichterschein", "nicht gekommen", "ausfall", "versaum")) {
            f = Function.NO_SHOW_RATE;
        } else if (has(q, "annul", "cancel", "storn", "abgesagt", "absage")) {
            f = Function.CANCELLATIONS;
        } else if (has(q, "occupation", "taux de remplissage", "rempli", "charge", "occupancy", "utilisation",
                "utilization", "workload", "busy", "full", "auslastung", "belegung", "voll")) {
            f = Function.OCCUPANCY;
        } else if (has(q, "delai", "a l'avance", "lead time", "in advance", "how far ahead", "vorlauf", "im voraus")) {
            f = Function.LEAD_TIME;
        } else {
            f = Function.APPOINTMENTS;
        }
        return withDefaults(new Intent(f, periodByRules(q), breakdownByRules(q)), question);
    }

    static PeriodKey periodByRules(String q) {
        if (has(q, "semaine derniere", "la semaine passee", "last week", "letzte woche", "vorige woche", "vergangene woche")) {
            return PeriodKey.LAST_WEEK;
        }
        if (has(q, "cette semaine", "this week", "diese woche")) {
            return PeriodKey.THIS_WEEK;
        }
        if (has(q, "mois dernier", "mois passe", "last month", "letzten monat", "letzter monat", "vormonat", "vorigen monat")) {
            return PeriodKey.LAST_MONTH;
        }
        if (has(q, "ce mois", "this month", "diesen monat", "dieser monat")) {
            return PeriodKey.THIS_MONTH;
        }
        if (has(q, "6 mois", "six mois", "6 months", "six months", "6 monate", "sechs monate", "halbjahr")) {
            return PeriodKey.LAST_6_MONTHS;
        }
        if (has(q, "12 mois", "douze mois", "12 months", "twelve months", "12 monate", "zwolf monate", "last year",
                "annee derniere", "letztes jahr")) {
            return PeriodKey.LAST_12_MONTHS;
        }
        if (has(q, "cette annee", "this year", "dieses jahr", "depuis janvier", "since january", "seit januar")) {
            return PeriodKey.THIS_YEAR;
        }
        return PeriodKey.LAST_3_MONTHS;
    }

    static Breakdown breakdownByRules(String q) {
        if (has(q, "jour de la semaine", "jours de la semaine", "par jour", "quels jours", "quel jour", "weekday", "day of the week",
                "by day", "which days", "which day", "wochentag", "pro tag", "nach tag", "welche tage", "welchen tagen", "welcher tag")) {
            return Breakdown.WEEKDAY;
        }
        if (has(q, "par semaine", "per week", "by week", "weekly", "pro woche", "wochentlich")) {
            return Breakdown.WEEK;
        }
        if (has(q, "par statut", "by status", "nach status")) {
            return Breakdown.STATUS;
        }
        if (has(q, "par mois", "per month", "by month", "monthly", "mensuel", "pro monat", "monatlich")) {
            return Breakdown.MONTH;
        }
        return null;
    }

    /** Lower case, without accents, so "décembre" and "decembre" (or "Wochentag") match the same rule. */
    static String normalize(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return " " + n.replace('’', '\'').replaceAll("\\s+", " ") + " ";
    }

    private static boolean has(String q, String... words) {
        for (String w : words) {
            if (q.contains(w)) {
                return true;
            }
        }
        return false;
    }
}
