package com.cabinet.assistant.llm;

/** Port to the language model. The assistant code depends only on this interface (tests use a fake). */
public interface LlmClient {

    /** One question, one answer: no conversation history is kept. */
    String chat(String systemPrompt, String userPrompt);

    /** Same, but the model must answer with one JSON object (used to read the intent of a statistics question). */
    String chatJson(String systemPrompt, String userPrompt);
}
