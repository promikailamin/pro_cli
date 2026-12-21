package com.promikailamin.procli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A single conversation session: its name, metadata, message history, and
 * context-window policy. Sessions are persisted to disk as JSON so memory/RAM
 * usage stays bounded — only the active session's history is kept in memory.
 */
public final class Session {

    public final String name;
    public final Path file;
    public Instant created_at;
    public Instant last_accessed_at;
    public String model;
    public int max_context_chars;
    public int keep_recent_messages;
    public final List<OllamaClient.Message> history;

    private final ContextWindow context_window;

    public Session(String name, Path dir, String model,
                   int max_context_chars, int keep_recent_messages) throws IOException {
        this.name = name;
        this.model = model;
        this.max_context_chars = max_context_chars;
        this.keep_recent_messages = keep_recent_messages;
        this.history = new ArrayList<>();
        this.context_window = new ContextWindow(max_context_chars, keep_recent_messages);
        this.created_at = Instant.now();
        this.last_accessed_at = Instant.now();
        this.file = dir.resolve(name + ".json");
        // parent dirs created by SessionManager
    }

    /** Load an existing session from its JSON file. */
    public static Session load(Path file) throws IOException {
        String json = java.nio.file.Files.readString(file, StandardCharsets.UTF_8);
        @SuppressWarnings("unchecked")
        Map<String, Object> obj = Json.as_map(Json.decode(json));
        String name = Json.as_string(obj.get("name"));
        String model = Json.as_string(obj.getOrDefault("model", "qwen2.5-coder:7b"));
        Number mc = (Number) obj.getOrDefault("max_context_chars", 40000);
        Number kr = (Number) obj.getOrDefault("keep_recent_messages", 20);
        Path dir = file.getParent();
        Session s = new Session(name, dir, model, mc.intValue(), kr.intValue());
        s.created_at = Instant.parse(Json.as_string(obj.getOrDefault("created_at", s.created_at.toString())));
        s.last_accessed_at = Instant.parse(Json.as_string(obj.getOrDefault("last_accessed_at", s.last_accessed_at.toString())));
        @SuppressWarnings("unchecked")
        List<Map<String, String>> msgs = Json.as_list(obj.getOrDefault("history", List.of()));
        for (Map<String, String> m : msgs) {
            s.history.add(new OllamaClient.Message(m.get("role"), m.get("content")));
        }
        return s;
    }

    /** Persist this session to disk (bounded: history already trimmed by window). */
    public void save() throws IOException {
        this.last_accessed_at = Instant.now();
        List<Map<String, String>> msgs = new ArrayList<>();
        for (OllamaClient.Message m : history) {
            Map<String, String> mm = new LinkedHashMap<>();
            mm.put("role", m.role());
            mm.put("content", m.content());
            msgs.add(mm);
        }
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("name", name);
        obj.put("model", model);
        obj.put("max_context_chars", max_context_chars);
        obj.put("keep_recent_messages", keep_recent_messages);
        obj.put("created_at", created_at.toString());
        obj.put("last_accessed_at", last_accessed_at.toString());
        obj.put("history", msgs);
        java.nio.file.Files.writeString(file, Json.encode(obj), StandardCharsets.UTF_8);
    }

    /** Touch last-accessed time without writing. */
    public void touch() { this.last_accessed_at = Instant.now(); }

    /** Apply context-window trimming to keep RAM bounded. Returns messages dropped. */
    public int trim_context() {
        return context_window.trim(history);
    }

    public long current_chars() {
        return ContextWindow.current_chars(history);
    }

    public String to_string() {
        return String.format("%s (model=%s, msgs=%d, chars=%d, accessed=%s)",
                name, model, history.size(), current_chars(), last_accessed_at);
    }
}
