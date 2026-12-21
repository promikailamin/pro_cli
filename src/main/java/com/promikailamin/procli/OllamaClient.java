package com.promikailamin.procli;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Client for an Ollama-compatible chat API (e.g. /api/chat).
 * Pure JDK: uses java.net.http.HttpClient and the bundled Json helper.
 */
public final class OllamaClient {

    public record Message(String role, String content) { }

    private final String base_url;
    private String model;
    private final HttpClient http_client;
    private final List<Message> history;

    public OllamaClient(String base_url, String model) {
        this.base_url = base_url.endsWith("/") ? base_url.substring(0, base_url.length() - 1) : base_url;
        this.model = model;
        this.http_client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.history = new ArrayList<>();
    }

    public String base_url() { return base_url; }
    public String model() { return model; }
    public void set_model(String model) { this.model = model; }
    public List<Message> history() { return history; }
    public void clear_history() { history.clear(); }

    /**
     * Send a user message, stream the assistant's text back via {@code on_delta},
     * append both messages to history, and return the full assistant response.
     */
    public String chat(String user_message, Consumer<String> on_delta) throws Exception {
        history.add(new Message("user", user_message));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        List<Map<String, String>> msgs = new ArrayList<>();
        for (Message m : history) {
            Map<String, String> mm = new LinkedHashMap<>();
            mm.put("role", m.role());
            mm.put("content", m.content());
            msgs.add(mm);
        }
        body.put("messages", msgs);
        body.put("stream", true);

        String json = Json.encode(body);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base_url + "/api/chat"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/x-ndjson")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofMinutes(10))
                .build();

        StringBuilder full = new StringBuilder();
        HttpResponse<String> response = http_client.send(request, HttpResponse.BodyHandlers.ofString());

        int status = response.statusCode();
        String body_text = response.body();
        if (status < 200 || status >= 300) {
            throw new RuntimeException("Ollama API returned HTTP " + status + ": " + body_text);
        }

        // Ollama streaming returns newline-delimited JSON objects.
        for (String line : body_text.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            Object parsed = Json.decode(trimmed);
            @SuppressWarnings("unchecked")
            Map<String, Object> obj = (Map<String, Object>) parsed;
            boolean done = Boolean.TRUE.equals(obj.get("done"));
            Object msg_obj = obj.get("message");
            if (msg_obj instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, String> msg = (Map<String, String>) msg_obj;
                String content = msg.get("content");
                if (content != null && !content.isEmpty()) {
                    full.append(content);
                    on_delta.accept(content);
                }
            }
            if (done) break;
        }

        String assistant_text = full.toString();
        history.add(new Message("assistant", assistant_text));
        return assistant_text;
    }

    /**
     * Non-streaming convenience: sends messages and returns the full assistant text.
     */
    public String chat(String user_message) throws Exception {
        final StringBuilder buf = new StringBuilder();
        String result = chat(user_message, buf::append);
        return result;
    }
}
