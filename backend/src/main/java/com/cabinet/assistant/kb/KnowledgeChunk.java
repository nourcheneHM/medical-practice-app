package com.cabinet.assistant.kb;

import java.util.Set;

/**
 * One section of a guide page: the unit that is embedded and retrieved.
 *
 * @param audience roles allowed to retrieve it: visitor, patient, doctor, secretary, admin
 * @param status   implemented, partial or planned
 * @param text     the section text, without the page title
 */
public record KnowledgeChunk(String docId, String title, String module, Set<String> audience, String status,
                             String heading, String text) {

    public boolean visibleTo(String role) {
        return audience.contains(role);
    }

    public boolean isPlanned() {
        return "planned".equals(status);
    }

    /** What the embedding model sees: the title and heading give context to a short section. */
    public String embeddingText() {
        return title + "\n" + heading + "\n\n" + text;
    }
}
