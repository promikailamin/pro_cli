package com.promikailamin.procli;

import java.util.List;

/**
 * Bounded context window for conversation history.
 *
 * Instead of growing history indefinitely (which would consume unbounded RAM and
 * exceed the model's context length), this trims older messages so the total
 * character/token budget stays within a configurable limit while always keeping
 * the most recent messages intact.
 */
public final class ContextWindow {

    /** Max total characters retained across the conversation (approx. token budget). */
    private final int max_chars;
    /** Always keep at least this many of the most recent messages. */
    private final int keep_recent_messages;

    public ContextWindow(int max_chars, int keep_recent_messages) {
        this.max_chars = max_chars;
        this.keep_recent_messages = Math.max(1, keep_recent_messages);
    }

    /** Max chars allowed. */
    public int max_chars() { return max_chars; }

    /**
     * Trim {@code history} in place so total content length stays within max_chars,
     * dropping oldest messages first but never dropping the last keep_recent_messages.
     *
     * @return number of messages dropped.
     */
    public int trim(List<OllamaClient.Message> history) {
        if (history.isEmpty()) return 0;
        int n = history.size();
        int keep = Math.min(keep_recent_messages, n);

        // Compute total length of the messages we are allowed to consider dropping
        // (everything except the protected recent tail).
        int drop_consider_end = n - keep;
        long total = 0;
        for (int i = 0; i < n; i++) {
            total += history.get(i).content().length() + history.get(i).role().length() + 4;
        }

        int dropped = 0;
        int drop_idx = 0;
        while (total > max_chars && drop_idx < drop_consider_end) {
            OllamaClient.Message m = history.get(drop_idx);
            total -= (m.content().length() + m.role().length() + 4);
            dropped++;
            drop_idx++;
        }

        if (dropped > 0) {
            history.subList(0, dropped).clear();
        }
        return dropped;
    }

    /** Estimate total characters currently held by history. */
    public static long current_chars(List<OllamaClient.Message> history) {
        long total = 0;
        for (OllamaClient.Message m : history) {
            total += m.content().length() + m.role().length() + 4;
        }
        return total;
    }
}
