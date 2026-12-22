package com.promikailamin.procli;

import java.io.IOException;
import java.util.List;

/**
 * Handles slash commands for the agent CLI, including conversation, session,
 * context-window, and memory management.
 */
public final class CommandHandler {

    public enum Action {
        CONTINUE,   // keep running, no state change
        EXIT,
        SESSION_CHANGED,
        CONTEXT_CHANGED
    }

    public record Result(Action action, String message, String detail) { }

    private final OllamaClient client;
    private final SessionManager sessions;
    private final WebClient web_client;

    public CommandHandler(OllamaClient client, SessionManager sessions) {
        this.client = client;
        this.sessions = sessions;
        this.web_client = new WebClient();
    }

    public boolean is_command(String line) {
        return line != null && !line.isBlank() && line.trim().startsWith("/");
    }

    public Result execute(String raw) {
        String line = raw.trim();
        String[] parts = line.split("\\s+", 2);
        String cmd = parts[0].toLowerCase();
        String arg = parts.length > 1 ? parts[1].trim() : "";

        switch (cmd) {
            case "/help", "/h" -> {
                return new Result(Action.CONTINUE, help_text(), null);
            }
            case "/exit", "/quit", "/q" -> {
                return new Result(Action.EXIT, "Goodbye!", null);
            }
            case "/clear" -> {
                client.clear_history();
                return new Result(Action.CONTINUE, "Conversation history cleared (active session: " + sessions.active_name() + ").", null);
            }
            case "/history" -> {
                return new Result(Action.CONTINUE, format_history(), null);
            }
            case "/model" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Current model: " + client.model()
                            + "\nUsage: /model <name>   (e.g. /model qwen2.5-coder:7b)", null);
                }
                client.set_model(arg);
                try { sessions.active().model = arg; sessions.save_active(); } catch (IOException ignored) { }
                return new Result(Action.CONTINUE, "Model switched to: " + arg, arg);
            }
            case "/url" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Current endpoint: " + client.base_url()
                            + "\nUsage: /url <https://host:port>", null);
                }
                return new Result(Action.CONTINUE, "Endpoint set to: " + arg
                        + "\n(Note: restart the CLI to apply a new base URL.)", arg);
            }
            case "/info", "/status" -> {
                return new Result(Action.CONTINUE, status_text(), null);
            }
            case "/session" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, session_info(), null);
                }
                return new Result(Action.CONTINUE, "Unknown session subcommand: " + arg
                        + "\nUsage: /session   (show active)\n       /sessions   (list all)\n       /new <name>\n       /load <name>\n       /save\n       /delete <name>", null);
            }
            case "/sessions" -> {
                try {
                    List<String> names = sessions.list_session_names();
                    if (names.isEmpty()) {
                        return new Result(Action.CONTINUE, "(no saved sessions)", null);
                    }
                    StringBuilder sb = new StringBuilder("Saved sessions:\n");
                    for (String n : names) {
                        sb.append("  ").append(n).append(sessions.active_name().equals(n) ? "  [ACTIVE]" : "").append("\n");
                    }
                    return new Result(Action.CONTINUE, sb.toString().trim(), null);
                } catch (IOException e) {
                    return new Result(Action.CONTINUE, "Error listing sessions: " + e.getMessage(), null);
                }
            }
            case "/new" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Usage: /new <name>", null);
                }
                try {
                    Session s = sessions.create(arg);
                    client.set_model(s.model);
                    client.clear_history();
                    for (OllamaClient.Message m : s.history) {
                        // Replay history into client so context carries over.
                        client.history().add(m);
                    }
                    return new Result(Action.SESSION_CHANGED, "Created and switched to session: " + arg, arg);
                } catch (IOException e) {
                    return new Result(Action.CONTINUE, "Error creating session: " + e.getMessage(), null);
                } catch (IllegalArgumentException e) {
                    return new Result(Action.CONTINUE, e.getMessage(), null);
                }
            }
            case "/load" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Usage: /load <name>", null);
                }
                try {
                    Session s = sessions.load(arg);
                    client.set_model(s.model);
                    client.clear_history();
                    for (OllamaClient.Message m : s.history) {
                        client.history().add(m);
                    }
                    return new Result(Action.SESSION_CHANGED, "Loaded session: " + arg, arg);
                } catch (IOException e) {
                    return new Result(Action.CONTINUE, "Error loading session: " + e.getMessage(), null);
                } catch (IllegalArgumentException e) {
                    return new Result(Action.CONTINUE, e.getMessage(), null);
                }
            }
            case "/save" -> {
                try {
                    sessions.save_active();
                    return new Result(Action.CONTINUE, "Saved active session: " + sessions.active_name(), null);
                } catch (IOException e) {
                    return new Result(Action.CONTINUE, "Error saving session: " + e.getMessage(), null);
                }
            }
            case "/delete" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Usage: /delete <name>", null);
                }
                try {
                    boolean ok = sessions.delete(arg);
                    if (!ok) return new Result(Action.CONTINUE, "No such session: " + arg, null);
                    return new Result(Action.CONTINUE, "Deleted session: " + arg, arg);
                } catch (IOException e) {
                    return new Result(Action.CONTINUE, "Error deleting session: " + e.getMessage(), null);
                }
            }
            case "/context" -> {
                Session s = sessions.active();
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, context_info(s), null);
                }
                String[] ca = arg.split("\\s+");
                if (ca.length < 1) {
                    return new Result(Action.CONTINUE, "Usage: /context [max_chars] [keep_recent]", null);
                }
                try {
                    int max_chars = Integer.parseInt(ca[0]);
                    int keep = ca.length > 1 ? Integer.parseInt(ca[1]) : s.keep_recent_messages;
                    if (max_chars < 256) max_chars = 256;
                    if (keep < 1) keep = 1;
                    s.max_context_chars = max_chars;
                    s.keep_recent_messages = keep;
                    int dropped = s.trim_context();
                    try { sessions.save_active(); } catch (IOException ignored) { }
                    return new Result(Action.CONTEXT_CHANGED,
                            "Context window set: max_chars=" + max_chars + ", keep_recent=" + keep
                            + ". Trimmed " + dropped + " old message(s).", null);
                } catch (NumberFormatException e) {
                    return new Result(Action.CONTINUE, "Invalid numbers. Usage: /context [max_chars] [keep_recent]", null);
                }
            }
            case "/memory" -> {
                return new Result(Action.CONTINUE, memory_info(), null);
            }
            case "/fetch" -> {
                if (arg.isEmpty()) {
                    return new Result(Action.CONTINUE, "Usage: /fetch <url>\n       /fetch <url> <method>   (GET or POST)", null);
                }
                String[] url_parts = arg.split("\\s+", 2);
                String url = url_parts[0];
                String method = url_parts.length > 1 ? url_parts[1].toUpperCase() : "GET";
                try {
                    WebClient.Response response;
                    if ("POST".equals(method)) {
                        response = web_client.post_json(url, "{}");
                    } else {
                        response = web_client.get(url);
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("HTTP ").append(response.status_code()).append("\n");
                    response.headers().forEach((key, value) -> {
                        sb.append(key).append(": ").append(value).append("\n");
                    });
                    sb.append("\n");
                    String body = response.body();
                    if (body.length() > 4000) {
                        sb.append(body.substring(0, 4000)).append("\n... [truncated, ").append(body.length() - 4000).append(" more bytes]");
                    } else {
                        sb.append(body);
                    }
                    return new Result(Action.CONTINUE, sb.toString(), null);
                } catch (Exception e) {
                    return new Result(Action.CONTINUE, "Internet access error: " + e.getMessage(), null);
                }
            }
            case "/trim" -> {
                int dropped = sessions.trim_active_context();
                try { sessions.save_active(); } catch (IOException ignored) { }
                return new Result(Action.CONTINUE, "Trimmed " + dropped + " old message(s) to stay within RAM/context bounds.", null);
            }
            default -> {
                return new Result(Action.CONTINUE, "Unknown command: " + cmd
                        + "\nType /help for available commands.", null);
            }
        }
    }

    private String help_text() {
        return """
                pro_cli - pure Java agent CLI with sessions & context management
                Conversation:
                  <text>             Send a message to the LLM (streamed)
                  !<cmd>             Run a shell command locally (e.g. !pwd, !ls)
                  /help, /h          Show this help
                  /history           Show conversation history
                  /clear             Clear conversation history
                  /model             Show current model
                  /model <name>      Switch model (e.g. /model qwen2.5-coder:7b)
                  /url               Show current endpoint
                  /url <url>         Set endpoint (requires restart to apply)
                Sessions & memory:
                  /session           Show active session info
                  /sessions          List all saved sessions
                  /new <name>        Create & switch to a new session
                  /load <name>       Load an existing session into memory
                  /save              Save active session to disk
                  /delete <name>     Delete a saved session
                  /context           Show context window stats
                  /context <max_chars> [keep_recent]  Set context window (RAM bound)
                  /memory            Show memory/session footprint
                  /trim              Manually trim old messages to fit context
                  /fetch <url>       Fetch any URL via HTTP GET/POST (internet access)
                Exit:
                  /exit, /quit, /q   Exit the CLI
                """.stripIndent();
    }

    private String status_text() {
        Session s = sessions.active();
        return String.format("""
                model:       %s
                endpoint:    %s
                session:     %s
                messages:    %d
                chars:       %d
                max_chars:   %d
                keep_recent: %d
                """,
                client.model(), client.base_url(), sessions.active_name(),
                s.history.size(), s.current_chars(), s.max_context_chars, s.keep_recent_messages
        ).stripIndent();
    }

    private String session_info() {
        Session s = sessions.active();
        return String.format("""
                Active session: %s
                  file:         %s
                  model:        %s
                  messages:     %d
                  chars:        %d / %d
                  keep_recent:  %d
                  created:      %s
                  last_accessed: %s
                """,
                s.name, s.file, s.model, s.history.size(), s.current_chars(), s.max_context_chars,
                s.keep_recent_messages, s.created_at, s.last_accessed_at
        ).stripIndent();
    }

    private String context_info(Session s) {
        return String.format("""
                Context window (active session: %s):
                  max_chars:      %d
                  keep_recent:    %d
                  current_chars:  %d
                  utilization:    %.1f%%
                """,
                s.name, s.max_context_chars, s.keep_recent_messages, s.current_chars(),
                s.max_context_chars > 0 ? (100.0 * s.current_chars() / s.max_context_chars) : 0.0
        ).stripIndent();
    }

    private String memory_info() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        long total = rt.totalMemory();
        long free = rt.freeMemory();
        long used = total - free;
        Session s = sessions.active();
        return String.format("""
                JVM memory:
                  max:      %d MB
                  total:    %d MB
                  used:     %d MB
                  free:     %d MB
                Session "%s" footprint:
                  messages: %d
                  chars:    %d (approx. %d KB)
                """,
                mb(max), mb(total), mb(used), mb(free),
                s.name, s.history.size(), s.current_chars(), (int) (s.current_chars() / 1024)
        ).stripIndent();
    }

    private static long mb(long bytes) { return bytes / (1024L * 1024L); }

    private String format_history() {
        Session s = sessions.active();
        if (s.history.isEmpty()) return "(no conversation history in session '" + s.name + "')";
        StringBuilder sb = new StringBuilder();
        for (OllamaClient.Message m : s.history) {
            sb.append("[").append(m.role()).append("] ").append(m.content()).append("\n\n");
        }
        return sb.toString().trim();
    }
}
