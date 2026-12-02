package com.cabinet.assistant;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the optional AI assistant (G-33). Off by default: the application works fully without it.
 *
 * @param enabled         app.assistant.enabled: both assistants answer 503 ASSISTANT_DISABLED when false
 * @param ollamaUrl       local model server; no question, guide page or figure leaves the practice's machine
 * @param chatModel       model that writes help answers and reads the intent of statistics questions
 * @param embeddingModel  model that turns guide sections and questions into vectors
 * @param knowledgeBase   guide pages (Markdown with a front matter block)
 * @param topK            guide sections retrieved per question
 * @param maxPages        the pages of the best sections are given whole to the model (pages are short)
 * @param minScore        below this cosine similarity the guide is considered silent and the model is not called
 * @param analyticsUseModel  read the intent of statistics questions with the model (keyword rules otherwise, or as fallback)
 */
@ConfigurationProperties(prefix = "app.assistant")
public record AssistantProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("http://localhost:11434") String ollamaUrl,
        @DefaultValue("llama3.1:8b") String chatModel,
        @DefaultValue("bge-m3") String embeddingModel,
        @DefaultValue("classpath*:assistant/kb/**/*.md") String knowledgeBase,
        @DefaultValue("8") int topK,
        @DefaultValue("4") int maxPages,
        @DefaultValue("0.5") double minScore,
        @DefaultValue("true") boolean analyticsUseModel,
        @DefaultValue("120s") Duration timeout) {
}
