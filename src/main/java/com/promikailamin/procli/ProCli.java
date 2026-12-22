package com.promikailamin.procli;

import java.io.Console;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * pro_cli - a pure Java agent CLI (OpenCode/Codex style) with session,
 * context-window, and RAM management.
 *
 * Usage:
   java -cp pro_cli.jar com.promikailamin.procli.ProCli [base_url] [model] [sessions_dir]
 *
 * Defaults:
   base_url   = https://tenant-fabric-identification-interviews.trycloudflare.com
   model      = qwen2.5-coder:7b
   sessions_dir = ~/.pro_cli/sessions
 */
public final class ProCli {

    private static final String DEFAULT_URL =
            "https://tenant-fabric-identification-interviews.trycloudflare.com";
    private static final String DEFAULT_MODEL = "qwen2.5-coder:7b";
    private static final int DEFAULT_MAX_CONTEXT_CHARS = 40000; // ~10k tokens budget
    private static final int DEFAULT_KEEP_RECENT = 20;

    private static final String ANSI_RESET = "\u001B[0m";
    private static final String ANSI_USER = "\u001B[1;32m";     // bold green
    private static final String ANSI_ASSISTANT = "\u001B[1;36m"; // bold cyan
    private static final String ANSI_SYSTEM = "\u001B[1;33m";    // bold yellow
    private static final String ANSI_ERROR = "\u001B[1;31m";     // bold red

    private final OllamaClient client;
    private final SessionManager sessions;
    private final CommandHandler commands;
    private final boolean use_console;

    public ProCli(String base_url, String model, Path sessions_dir) throws IOException {
        this.client = new OllamaClient(base_url, model);
        this.sessions = new SessionManager(sessions_dir, model,
                DEFAULT_MAX_CONTEXT_CHARS, DEFAULT_KEEP_RECENT);
        this.commands = new CommandHandler(client, sessions);
        this.use_console = System.console() != null;
    }

    public static void main(String[] args) throws Exception {
        String base_url = (args.length > 0) ? args[0] : DEFAULT_URL;
        String model = (args.length > 1) ? args[1] : DEFAULT_MODEL;
        Path sessions_dir = (args.length > 2)
                ? Paths.get(args[2])
                : Paths.get(System.getProperty("user.home"), ".pro_cli", "sessions");

        ProCli cli = new ProCli(base_url, model, sessions_dir);
        cli.run();
    }

    public void run() throws Exception {
        print_banner();

        // Auto-resume default/most-recent session into memory.
        sessions.active();
        Session active = sessions.active();
        print_system("Resumed session: " + active.name
                + " (msgs=" + active.history.size()
                + ", chars=" + active.current_chars() + ")");
        System.out.println();

        if (use_console) {
            run_with_console();
        } else {
            run_with_scanner();
        }

        // Persist active session on exit (RAM bounded).
        try {
            sessions.close();
            print_system("Session saved to disk.");
        } catch (IOException e) {
            print_system(ANSI_ERROR + "Warning: could not save session: " + e.getMessage() + ANSI_RESET);
        }
    }

    private void print_banner() {
        System.out.println(ANSI_SYSTEM + "=== pro_cli - pure Java agent CLI ===" + ANSI_RESET);
        System.out.println(ANSI_SYSTEM + "Endpoint: " + client.base_url() + ANSI_RESET);
        System.out.println(ANSI_SYSTEM + "Model:    " + client.model() + ANSI_RESET);
        System.out.println(ANSI_SYSTEM + "Sessions: " + sessions.sessions_dir + ANSI_RESET);
        System.out.println(ANSI_SYSTEM + "Type /help for commands, /exit to quit." + ANSI_RESET);
        System.out.println();
    }

    private void run_with_console() throws Exception {
        Console console = System.console();
        StringBuilder pending = new StringBuilder();
        while (true) {
            String line = console.readLine(ANSI_USER + "you> " + ANSI_RESET);
            if (line == null) { // Ctrl-D
                if (pending.length() > 0) {
                    try {
                        CommandHandler.Result r = handle_input(pending.toString().trim());
                        print_system(r.message());
                    } catch (Exception e) {
                        print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                    }
                }
                System.out.println();
                break;
            }
            String trimmed = line.trim();

            // Blank line submits the accumulated multi-line message (interactive use).
            if (trimmed.isEmpty()) {
                if (pending.length() > 0) {
                    try {
                        CommandHandler.Result r = handle_input(pending.toString().trim());
                        print_system(r.message());
                        if (r.action() == CommandHandler.Action.EXIT) break;
                    } catch (Exception e) {
                        print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                    }
                    pending.setLength(0);
                }
                continue;
            }

            if (commands.is_command(trimmed)) {
                // Submit any pending message first, then run the command.
                if (pending.length() > 0) {
                    try {
                        CommandHandler.Result r = handle_input(pending.toString().trim());
                        print_system(r.message());
                        pending.setLength(0);
                    } catch (Exception e) {
                        print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                        pending.setLength(0);
                    }
                }
                CommandHandler.Result r = commands.execute(trimmed);
                print_system(r.message());
                if (r.action() == CommandHandler.Action.EXIT) break;
                continue;
            }

            // Shell command: lines starting with ! are executed locally and output shown.
            if (trimmed.startsWith("!")) {
                String cmd = trimmed.substring(1).trim();
                if (!cmd.isEmpty()) {
                    try {
                        String output = run_shell_command(cmd);
                        print_system(output);
                    } catch (Exception e) {
                        print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                    }
                }
                continue;
            }

            // A single non-command line is sent immediately. If there is already
            // a pending multi-line message, accumulate this line into it instead
            // (blank line above submits the accumulated message).
            if (pending.length() == 0) {
                try {
                    CommandHandler.Result r = handle_input(trimmed);
                    print_system(r.message());
                    if (r.action() == CommandHandler.Action.EXIT) break;
                } catch (Exception e) {
                    print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                }
                continue;
            }

            // Accumulate multi-line input.
            pending.append('\n').append(line);
        }
    }

    private void run_with_scanner() throws Exception {
        try (Scanner scanner = new Scanner(System.in)) {
            StringBuilder pending = new StringBuilder();
            while (true) {
                System.out.print(ANSI_USER + "you> " + ANSI_RESET);
                if (!scanner.hasNextLine()) break;
                String line = scanner.nextLine();
                String trimmed = line.trim();

                // Blank line submits the accumulated multi-line message (interactive use).
                if (trimmed.isEmpty()) {
                    if (pending.length() > 0) {
                        try {
                            CommandHandler.Result r = handle_input(pending.toString().trim());
                            print_system(r.message());
                            if (r.action() == CommandHandler.Action.EXIT) break;
                        } catch (Exception e) {
                            print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                        }
                        pending.setLength(0);
                    }
                    continue;
                }

                if (commands.is_command(trimmed)) {
                    // Submit any accumulated message before running the command.
                    if (pending.length() > 0) {
                        try {
                            CommandHandler.Result r = handle_input(pending.toString().trim());
                            print_system(r.message());
                            pending.setLength(0);
                        } catch (Exception e) {
                            print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                            pending.setLength(0);
                        }
                    }
                    CommandHandler.Result r = commands.execute(trimmed);
                    print_system(r.message());
                    if (r.action() == CommandHandler.Action.EXIT) break;
                    continue;
                }

                // Shell command: lines starting with ! are executed locally and output shown.
                if (trimmed.startsWith("!")) {
                    String cmd = trimmed.substring(1).trim();
                    if (!cmd.isEmpty()) {
                        try {
                            String output = run_shell_command(cmd);
                            print_system(output);
                        } catch (Exception e) {
                            print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                        }
                    }
                    continue;
                }

                // A single non-command line is sent immediately. If there is
                // already a pending multi-line message, accumulate this line
                // into it instead (blank line above submits the accumulated message).
                if (pending.length() == 0) {
                    try {
                        CommandHandler.Result r = handle_input(trimmed);
                        print_system(r.message());
                        if (r.action() == CommandHandler.Action.EXIT) break;
                    } catch (Exception e) {
                        print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                    }
                    continue;
                }

                // Accumulate multi-line input.
                pending.append('\n').append(line);
            }
            // Flush any remaining pending message at EOF.
            if (pending.length() > 0) {
                try {
                    CommandHandler.Result r = handle_input(pending.toString().trim());
                    print_system(r.message());
                } catch (Exception e) {
                    print_system(ANSI_ERROR + "Error: " + error_text(e) + ANSI_RESET);
                }
            }
        }
    }

    /**
     * Handle one input line. Runs an agent loop: sends the message to the LLM,
     * and if the assistant asks to run a shell command (a line starting with `!`),
     * executes it locally, streams the output, and feeds the result back to the LLM
     * until no more commands are requested.
     */
    private CommandHandler.Result handle_input(String trimmed) throws Exception {
        if (commands.is_command(trimmed)) {
            return commands.execute(trimmed);
        }

        Session active = sessions.active();

        // Enforce RAM/context bound: trim oldest messages from the session history.
        int dropped = active.trim_context();
        if (dropped > 0) {
            print_system(ANSI_SYSTEM + "[context trimmed " + dropped + " old message(s) to fit RAM bound]"
                    + ANSI_RESET);
        }

        // Sync session history -> client history so the model sees the trimmed context.
        client.clear_history();
        for (OllamaClient.Message m : active.history) {
            client.history().add(m);
        }

        // System hint: tell the LLM it can run shell commands via !command lines.
        client.history().add(0, new OllamaClient.Message("system",
            "You are a CLI agent. You can run shell commands on the user's machine by outputting "
            + "a line starting with `!` followed by the command (e.g. `!pwd`, `!ls`). "
            + "The CLI will execute it, stream the output, and feed the result back to you. "
            + "Use this when the user asks you to inspect or run things on their system."));

        // Agent loop: LLM may request shell commands via !command lines.
        String userMessage = trimmed;
        int maxRounds = 10; // prevent infinite loops
        for (int round = 0; round < maxRounds; round++) {
            print_system(ANSI_ASSISTANT + "assistant> " + ANSI_RESET, false);
            StringBuilder replyBuf = new StringBuilder();
            String reply = client.chat(userMessage, chunk -> {
                System.out.print(chunk);
                System.out.flush();
                replyBuf.append(chunk);
            });
            System.out.println();

            // Scan assistant response for shell commands (!command lines).
            String cmd = extractShellCommand(replyBuf.toString());
            if (cmd == null) {
                // No command requested: final answer, sync history and persist.
                active.history.clear();
                active.history.addAll(toSessionHistory(client.history()));
                try {
                    sessions.save_active();
                } catch (IOException e) {
                    print_system(ANSI_ERROR + "Warning: session save failed: " + e.getMessage() + ANSI_RESET);
                }
                return new CommandHandler.Result(CommandHandler.Action.CONTINUE, null, null);
            }

            // Execute the requested shell command, stream output line by line.
            print_system(ANSI_SYSTEM + "[running: " + cmd + "]" + ANSI_RESET);
            String output;
            try {
                output = run_shell_command(cmd);
            } catch (Exception e) {
                output = "Error: " + error_text(e);
            }

            // Feed command output back to the LLM as a follow-up user message.
            userMessage = "Command output:\n" + output + "\n\nBased on the above, continue or answer the user.";
        }

        // Max rounds reached: stop and persist.
        active.history.clear();
        active.history.addAll(toSessionHistory(client.history()));
        try {
            sessions.save_active();
        } catch (IOException e) {
            print_system(ANSI_ERROR + "Warning: session save failed: " + e.getMessage() + ANSI_RESET);
        }
        return new CommandHandler.Result(CommandHandler.Action.CONTINUE, null, null);
    }

    /**
     * Extract the first shell command from assistant text. A command is a line
     * that starts with `!` (the rest of the line is the shell command).
     * Returns null if no command is found.
     */
    private String extractShellCommand(String text) {
        if (text == null || text.isBlank()) return null;
        for (String line : text.split("\n", -1)) {
            String t = line.trim();
            if (t.startsWith("!") && t.length() > 1) {
                return t.substring(1).trim();
            }
        }
        return null;
    }

    /**
     * Copy client history into session history, dropping system hint messages
     * so they are not persisted to disk.
     */
    private List<OllamaClient.Message> toSessionHistory(List<OllamaClient.Message> history) {
        List<OllamaClient.Message> out = new ArrayList<>();
        for (OllamaClient.Message m : history) {
            if (!"system".equals(m.role())) out.add(m);
        }
        return out;
    }

    private void print_system(String message) {
        print_system(message, true);
    }

    private void print_system(String message, boolean new_line) {
        if (message == null) return;
        if (new_line) {
            System.out.println(ANSI_SYSTEM + message + ANSI_RESET);
        } else {
            System.out.print(ANSI_SYSTEM + message + ANSI_RESET);
        }
    }

    private String error_text(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) {
            msg = e.getClass().getSimpleName();
        }
        return msg;
    }

    /**
     * Run a shell command and stream its output line by line (token by token)
     * to stdout as it is produced. Returns the combined stdout output.
     */
    private String run_shell_command(String command) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
        pb.redirectErrorStream(true); // merge stderr into stdout
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
                System.out.print(line);
                System.out.println();
                System.out.flush();
            }
        }

        int exitCode = process.waitFor();
        output.append("(exit code: ").append(exitCode).append(')');
        return output.toString();
    }
}
