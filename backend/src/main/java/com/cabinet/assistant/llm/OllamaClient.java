package com.cabinet.assistant.llm;

import com.cabinet.assistant.AssistantProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Adapter for a local Ollama server (https://ollama.com). The models run on the practice's own machine: no question,
 * guide page or figure is sent to an outside service.
 */
@Component
class OllamaClient implements LlmClient, EmbeddingClient {

    private static final int EMBED_BATCH = 32;

    private final RestClient http;
    private final AssistantProperties props;

    OllamaClient(AssistantProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout((int) props.timeout().toMillis());
        this.http = RestClient.builder().baseUrl(props.ollamaUrl()).requestFactory(factory).build();
        this.props = props;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += EMBED_BATCH) {
            List<String> batch = texts.subList(from, Math.min(texts.size(), from + EMBED_BATCH));
            EmbedResponse response = call(() -> http.post().uri("/api/embed")
                    .body(new EmbedRequest(props.embeddingModel(), batch))
                    .retrieve().body(EmbedResponse.class));
            if (response == null || response.embeddings() == null || response.embeddings().size() != batch.size()) {
                throw new AssistantUnavailableException(new IllegalStateException("Unexpected embedding response"));
            }
            for (List<Double> values : response.embeddings()) {
                float[] v = new float[values.size()];
                for (int i = 0; i < v.length; i++) {
                    v[i] = values.get(i).floatValue();
                }
                vectors.add(v);
            }
        }
        return vectors;
    }

    @Override
    public String chat(String systemPrompt, String userPrompt) {
        return send(systemPrompt, userPrompt, null);
    }

    @Override
    public String chatJson(String systemPrompt, String userPrompt) {
        return send(systemPrompt, userPrompt, "json");
    }

    private String send(String systemPrompt, String userPrompt, String format) {
        // Low temperature: answers must stick to the guide, and intents must be stable.
        ChatRequest request = new ChatRequest(props.chatModel(),
                List.of(new Message("system", systemPrompt), new Message("user", userPrompt)), false, format,
                Map.of("temperature", 0.1, "num_ctx", 8192));
        ChatResponse response = call(() -> http.post().uri("/api/chat").body(request).retrieve().body(ChatResponse.class));
        if (response == null || response.message() == null || response.message().content() == null) {
            throw new AssistantUnavailableException(new IllegalStateException("Empty chat response"));
        }
        return response.message().content().strip();
    }

    private static <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientException e) {
            throw new AssistantUnavailableException(e);
        }
    }

    record EmbedRequest(String model, List<String> input) {
    }

    record EmbedResponse(List<List<Double>> embeddings) {
    }

    record Message(String role, String content) {
    }

    record ChatRequest(String model, List<Message> messages, boolean stream, String format, Map<String, Object> options) {
    }

    record ChatResponse(Message message) {
    }
}
