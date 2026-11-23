package com.cabinet.reporting.check;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Minimal client of the Metabase REST API (pinned open-source version, docs/reporting.md). Authenticates either with an
 * API key, sent only in the {@code X-API-Key} header, or with a session of a person (identity checks, C6). The key is
 * never logged and is redacted from every error message.
 */
public final class MetabaseApi {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final String baseUrl;
    private final String header;
    private final String secret;

    /** An answer: HTTP status and parsed body (a JSON string node when the body is not JSON). */
    public record Response(int status, JsonNode body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private MetabaseApi(String baseUrl, String header, String secret) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.header = header;
        this.secret = secret;
    }

    public static MetabaseApi withApiKey(String baseUrl, String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("METABASE_CHECK_API_KEY is not set");
        }
        return new MetabaseApi(baseUrl, "X-API-Key", apiKey);
    }

    /** Unauthenticated client (public endpoints only: health, session properties, first set-up). */
    public static MetabaseApi anonymous(String baseUrl) {
        return new MetabaseApi(baseUrl, null, null);
    }

    /** Logs in as a person (POST /api/session) and returns a client acting with that person's rights. */
    public static MetabaseApi asPerson(String baseUrl, String email, String password) {
        MetabaseApi anonymous = new MetabaseApi(baseUrl, null, null);
        Response r = anonymous.send("POST", "/api/session",
                JSON.createObjectNode().put("username", email).put("password", password));
        if (!r.ok() || !r.body().path("id").isString()) {
            throw new IllegalStateException("login failed for " + email + " (HTTP " + r.status() + ")");
        }
        return new MetabaseApi(baseUrl, "X-Metabase-Session", r.body().path("id").asString());
    }

    public Response get(String path) {
        return send("GET", path, null);
    }

    public Response post(String path, JsonNode body) {
        return send("POST", path, body);
    }

    public Response put(String path, JsonNode body) {
        return send("PUT", path, body);
    }

    public Response delete(String path) {
        return send("DELETE", path, null);
    }

    /** GET that must succeed. */
    public JsonNode read(String path) {
        Response r = get(path);
        if (!r.ok()) {
            throw new IllegalStateException("GET " + path + " failed: HTTP " + r.status());
        }
        return r.body();
    }

    public static ObjectMapper json() {
        return JSON;
    }

    private Response send(String method, String path, JsonNode body) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (header != null) {
            b.header(header, secret);
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8));
        try {
            HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String text = r.body() == null ? "" : r.body();
            JsonNode parsed;
            try {
                parsed = text.isBlank() ? JSON.getNodeFactory().nullNode() : JSON.readTree(text);
            } catch (RuntimeException notJson) {
                parsed = JSON.getNodeFactory().stringNode(text);
            }
            return new Response(r.statusCode(), parsed);
        } catch (IOException e) {
            throw new IllegalStateException(redact(method + " " + path + " failed: " + e.getMessage()), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
    }

    private String redact(String message) {
        return secret == null || message == null ? message : message.replace(secret, "<redacted>");
    }
}
