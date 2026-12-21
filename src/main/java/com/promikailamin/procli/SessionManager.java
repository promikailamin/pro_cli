package com.promikailamin.procli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Manages multiple on-disk sessions. Only the active session lives in memory,
 * giving strict RAM bounds. Provides list/create/load/save/delete/switch.
 */
public final class SessionManager {

    public final Path sessions_dir;
    private Session active_session;
    private final String default_model;
    private final int default_max_context_chars;
    private final int default_keep_recent_messages;

    public SessionManager(Path sessions_dir, String default_model,
                          int default_max_context_chars, int default_keep_recent_messages) throws IOException {
        this.sessions_dir = sessions_dir;
        this.default_model = default_model;
        this.default_max_context_chars = default_max_context_chars;
        this.default_keep_recent_messages = default_keep_recent_messages;
        Files.createDirectories(sessions_dir);
    }

    public List<Path> list_session_files() throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(sessions_dir)) {
            s.filter(p -> p.toString().endsWith(".json")).forEach(out::add);
        }
        out.sort(Comparator.comparingLong(p -> {
            try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return 0; }
        }));
        return out;
    }

    public List<String> list_session_names() throws IOException {
        List<String> names = new ArrayList<>();
        for (Path p : list_session_files()) {
            names.add(p.getFileName().toString().replaceFirst("\\.json$", ""));
        }
        return names;
    }

    public boolean exists(String name) {
        return sessions_dir.resolve(name + ".json").toFile().exists();
    }

    /** Create a new session (in memory, not yet saved to disk). */
    public Session create(String name) throws IOException {
        if (exists(name)) throw new IllegalArgumentException("Session already exists: " + name);
        active_session = new Session(name, sessions_dir, default_model,
                default_max_context_chars, default_keep_recent_messages);
        active_session.save();
        return active_session;
    }

    /** Load an existing session into memory as active. */
    public Session load(String name) throws IOException {
        Path file = sessions_dir.resolve(name + ".json");
        if (!file.toFile().exists()) throw new IllegalArgumentException("No such session: " + name);
        active_session = Session.load(file);
        return active_session;
    }

    public Session active() {
        if (active_session == null) {
            // Auto-resume the most recently modified session if any exist.
            List<Path> files;
            try { files = list_session_files(); } catch (IOException e) { throw new IllegalStateException("cannot list sessions", e); }
            if (!files.isEmpty()) {
                try { active_session = Session.load(files.get(files.size() - 1)); }
                catch (IOException e) { throw new IllegalStateException("cannot load session", e); }
            } else {
                try { active_session = create("default"); }
                catch (IOException e) { throw new IllegalStateException("cannot create default session", e); }
            }
        }
        return active_session;
    }

    /** Save the active session to disk. */
    public void save_active() throws IOException {
        if (active_session != null) active_session.save();
    }

    /** Delete a session file. If it's active, clear active reference. */
    public boolean delete(String name) throws IOException {
        Path file = sessions_dir.resolve(name + ".json");
        if (!file.toFile().exists()) return false;
        if (active_session != null && active_session.name.equals(name)) active_session = null;
        Files.delete(file);
        return true;
    }

    /** Trim context of the active session to enforce RAM bounds. */
    public int trim_active_context() {
        if (active_session == null) return 0;
        return active_session.trim_context();
    }

    public String active_name() {
        return active_session == null ? "(none)" : active_session.name;
    }

    /** Close/persist everything. */
    public void close() throws IOException {
        save_active();
    }
}
