package com.cabinet.assistant.llm;

import java.util.List;

/** Port to the embedding model: turns texts into vectors so that similar meanings get similar vectors. */
public interface EmbeddingClient {

    /** One vector per text, in the same order. */
    List<float[]> embed(List<String> texts);
}
