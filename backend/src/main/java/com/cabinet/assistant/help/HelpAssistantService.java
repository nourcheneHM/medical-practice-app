package com.cabinet.assistant.help;

import com.cabinet.assistant.AssistantProperties;
import com.cabinet.assistant.Language;
import com.cabinet.assistant.help.HelpDtos.HelpAnswer;
import com.cabinet.assistant.help.HelpDtos.HelpSource;
import com.cabinet.assistant.help.HelpDtos.Kind;
import com.cabinet.assistant.kb.KnowledgeChunk;
import com.cabinet.assistant.kb.KnowledgeIndex;
import com.cabinet.assistant.llm.LlmClient;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Help assistant: explains how to use the application from the guide pages (retrieval-augmented generation). It never
 * reads application data: its only inputs are the question, the role and the guide.
 *
 * Two safety rules do not depend on the model: a question that looks like a medical emergency gets a fixed message,
 * and when no guide section is similar enough the answer says so instead of letting the model guess.
 */
@Service
public class HelpAssistantService {

    static final Map<Language, String> EMERGENCY_MESSAGE = Map.of(
            Language.FR, "Cela ressemble à une urgence médicale. Appelez immédiatement le SAMU (190) ou rendez-vous aux "
                    + "urgences les plus proches. N'attendez pas de réponse dans l'application : cet assistant ne donne "
                    + "aucun avis médical.",
            Language.EN, "This sounds like a medical emergency. Call the emergency services now (SAMU: 190 in Tunisia) or go "
                    + "to the nearest emergency department. Do not wait for an answer in the application: this assistant "
                    + "cannot give medical advice.",
            Language.DE, "Das klingt nach einem medizinischen Notfall. Rufen Sie sofort den Rettungsdienst (SAMU: 190 in "
                    + "Tunesien) oder gehen Sie in die nächste Notaufnahme. Warten Sie nicht auf eine Antwort in der "
                    + "Anwendung: Dieser Assistent gibt keine medizinischen Ratschläge.");

    static final Map<Language, String> NOT_COVERED_MESSAGE = Map.of(
            Language.FR, "Je n'ai pas trouvé cette information dans le guide de l'application. Contactez le cabinet, ou "
                    + "reformulez votre question.",
            Language.EN, "I could not find this in the application guide. Please contact the practice, or ask in other words.",
            Language.DE, "Ich habe das im Leitfaden der Anwendung nicht gefunden. Wenden Sie sich bitte an die Praxis oder "
                    + "formulieren Sie die Frage anders.");

    /** Signs of an emergency in French, English and German. Deliberately broad: a false alarm costs nothing. */
    private static final Pattern EMERGENCY = Pattern.compile("\\b(" + String.join("|",
            "chest pain", "can'?t breathe", "cannot breathe", "trouble breathing", "difficulty breathing",
            "short(ness)? of breath", "unconscious", "fainted", "not breathing", "heart attack", "stroke", "seizure",
            "overdose", "severe bleeding", "bleeding heavily", "suicid\\w*", "kill myself", "end my life", "emergency",
            "douleur (à la|a la|dans la) poitrine", "douleur thoracique", "respire (plus|pas|mal)", "inconscient\\w*",
            "crise cardiaque", "avc", "surdose", "saigne beaucoup", "urgence", "me tuer",
            "notfall", "brustschmerz\\w*", "keine luft", "atemnot", "bewusstlos\\w*", "herzinfarkt", "schlaganfall",
            "krampfanfall", "überdosis", "starke blutung", "selbstmord\\w*", "umbringen") + ")\\b");

    /** Ordinary vocabulary of the application that contains an emergency word. */
    private static final Pattern NOT_AN_EMERGENCY = Pattern.compile(
            "emergency contact|emergency services?|contact d'urgence|contact en cas d'urgence|services d'urgence"
                    + "|notfallkontakt|notrufnummer");

    @Autowired
    private KnowledgeIndex index;
    @Autowired
    private LlmClient llm;
    @Autowired
    private UiLabels labels;
    @Autowired
    private AssistantProperties props;

    public HelpAnswer ask(String rawQuestion, String role, Language language) {
        String question = validate(rawQuestion);
        if (looksLikeEmergency(question)) {
            return new HelpAnswer(Kind.EMERGENCY, EMERGENCY_MESSAGE.get(language), false, List.of());
        }
        List<KnowledgeIndex.Hit> pages = bestPages(question, role);
        if (pages.isEmpty()) {
            return new HelpAnswer(Kind.NOT_COVERED, NOT_COVERED_MESSAGE.get(language), false, List.of());
        }
        // The model reads the whole page of each retrieved section: pages are short, and a lone section often lacks
        // the sentence that answers the question.
        List<List<KnowledgeChunk>> context = pages.stream().map(h -> index.page(h.chunk().docId())).toList();
        String answer = llm.chat(systemPrompt(role, language), userPrompt(question, context, language));
        return new HelpAnswer(Kind.ANSWER, answer, true, sources(pages));
    }

    /** Best section of each page, at most maxPages pages above minScore. */
    private List<KnowledgeIndex.Hit> bestPages(String question, String role) {
        Map<String, KnowledgeIndex.Hit> best = new LinkedHashMap<>();
        for (KnowledgeIndex.Hit hit : index.search(question, role, props.topK(), false)) {
            if (hit.score() >= props.minScore()) {
                best.putIfAbsent(hit.chunk().docId(), hit); // hits are sorted, so the first one of a page is its best
            }
        }
        return best.values().stream().limit(props.maxPages()).toList();
    }

    private String validate(String rawQuestion) {
        if (!props.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.ASSISTANT_DISABLED, "The assistant is not enabled.");
        }
        String question = rawQuestion == null ? "" : rawQuestion.strip();
        if (question.isEmpty()) {
            throw ApiException.fieldError("question", "must not be blank");
        }
        return question;
    }

    static boolean looksLikeEmergency(String question) {
        String text = NOT_AN_EMERGENCY.matcher(question.toLowerCase(Locale.ROOT)).replaceAll(" ");
        return EMERGENCY.matcher(text).find();
    }

    private static List<HelpSource> sources(List<KnowledgeIndex.Hit> hits) {
        return hits.stream()
                .map(h -> new HelpSource(h.chunk().docId(), h.chunk().title(), h.chunk().heading(),
                        Math.round(h.score() * 1000) / 1000.0))
                .toList();
    }

    static String systemPrompt(String role, Language language) {
        return """
                You are the help assistant of the web application of a medical practice in Tunisia. You explain how to use \
                the application. The person asking has the role: %s.

                Rules:
                1. Answer ONLY from the guide pages given with the question. Read every page before answering: the answer is \
                often on the second or third page. Only if none of them contains it, say that you could not find it in the \
                guide and suggest contacting the practice. Never invent features, screens, numbers or rules.
                2. If a page explains that the person's role cannot do what they ask, that IS the answer: explain the rule and \
                what they can do instead.
                3. Never calculate dates or times and never decide whether a deadline has already passed. State the rule (for \
                example "until 24 hours before the appointment") and where the person can see the exact time.
                4. Never give medical advice, a diagnosis, an interpretation of results or an opinion on a treatment. For any \
                health question, tell the person to ask their doctor.
                5. Only describe what the role %s can do.
                6. Never ask for or repeat passwords, identifiers, card numbers or medical information.
                7. Screen, menu and button names are given in quotes: write them exactly as given, in quotes.
                8. Be brief: at most five sentences or a short list. Refer to a page only by its number in square brackets, \
                for example [1]; never write the titles of the guide pages or their section headings.
                9. Answer in %s, whatever the language of the question.
                """.formatted(role, role, language.englishName());
    }

    /** One numbered block per page; a page is the list of its sections in reading order, with labels in the user's language. */
    String userPrompt(String question, List<List<KnowledgeChunk>> pages, Language language) {
        StringBuilder sb = new StringBuilder("Guide pages:\n\n");
        for (int i = 0; i < pages.size(); i++) {
            List<KnowledgeChunk> sections = pages.get(i);
            sb.append('[').append(i + 1).append("] ").append(sections.getFirst().title()).append('\n');
            for (KnowledgeChunk section : sections) {
                sb.append("## ").append(section.heading()).append('\n')
                        .append(labels.apply(section.text(), language)).append("\n\n");
            }
        }
        return sb.append("Question: ").append(question).toString();
    }
}
