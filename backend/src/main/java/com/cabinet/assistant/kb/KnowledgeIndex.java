package com.cabinet.assistant.kb;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.cabinet.assistant.Language;
import com.cabinet.assistant.help.UiLabels;
import com.cabinet.assistant.llm.EmbeddingClient;

/**
 * In-memory vector index of the guide sections. The guide is small (a few hundred sections at most), so an exact
 * search over every vector is fast and needs no vector database.
 *
 * The role filter is applied BEFORE ranking: a section a role may not see is never a candidate, so retrieval can
 * never widen what a role learns.
 */
@Component
public class KnowledgeIndex {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndex.class);

    private final KnowledgeBaseLoader loader;
    private final EmbeddingClient embeddings;
    private final UiLabels labels;
    private volatile List<Entry> entries;

    public KnowledgeIndex(KnowledgeBaseLoader loader, EmbeddingClient embeddings, UiLabels labels) {
        this.loader = loader;
        this.embeddings = embeddings;
        this.labels = labels;
    }

    /** A retrieved section and its cosine similarity with the question (1 = same meaning). */
    public record Hit(KnowledgeChunk chunk, double score) {
    }

    private record Entry(KnowledgeChunk chunk, float[] vector) {
    }

    /** Builds the index on first use. If the model server is down, the next call tries again. */
    public void ensureBuilt() {
        if (entries != null) {
            return;
        }
        synchronized (this) {
            if (entries != null) {
                return;
            }
            long start = System.nanoTime();
            List<KnowledgeChunk> chunks = loader.load();
            // Screen names ({{menu.book}}) are embedded with their English labels; the multilingual model matches any language.
            List<float[]> vectors = embeddings.embed(chunks.stream().map(c -> labels.apply(c.embeddingText(), Language.EN)).toList());
            List<Entry> built = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                built.add(new Entry(chunks.get(i), normalize(vectors.get(i))));
            }
            entries = List.copyOf(built);
            log.info("Assistant knowledge index built: {} sections from {} pages in {} ms", built.size(),
                    chunks.stream().map(KnowledgeChunk::docId).distinct().count(), (System.nanoTime() - start) / 1_000_000);
        }
    }

    public List<Hit> search(String question, String role, int topK, boolean includePlanned) {
        ensureBuilt();
        float[] q = normalize(embeddings.embed(List.of(question)).getFirst());
        return entries.stream()
                .filter(e -> e.chunk().visibleTo(role))
                .filter(e -> includePlanned || !e.chunk().isPlanned())
                .map(e -> new Hit(e.chunk(), dot(q, e.vector())))
                .sorted(Comparator.comparingDouble(Hit::score).reversed())
                .limit(topK)
                .toList();
    }

    /** Every section of a page, in reading order: lets the model read the whole page of a retrieved section. */
    public List<KnowledgeChunk> page(String docId) {
        ensureBuilt();
        return entries.stream().map(Entry::chunk).filter(c -> c.docId().equals(docId)).toList();
    }

    public int size() {
        return entries == null ? 0 : entries.size();
    }

    static float[] normalize(float[] v) {
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = Math.sqrt(norm);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = norm == 0 ? 0 : (float) (v[i] / norm);
        }
        return out;
    }

    static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }
}
