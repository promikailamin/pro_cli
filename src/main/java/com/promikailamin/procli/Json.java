package com.promikailamin.procli;

import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON encoder/decoder.
 *
 * Supported values: Map (JSON object), List (JSON array), String, Boolean,
 * Number, null. Encoder escapes strings. Decoder is a small recursive-descent
 * parser handling objects, arrays, strings, numbers, booleans and null.
 */
public final class Json {

    private Json() { }

    /** Encode a Java value to compact JSON text. */
    public static String encode(Object value) {
        StringBuilder sb = new StringBuilder();
        encode_value(sb, value);
        return sb.toString();
    }

    private static void encode_value(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
            return;
        }
        if (value instanceof Map) {
            encode_map(sb, (Map<?, ?>) value);
            return;
        }
        if (value instanceof List) {
            encode_list(sb, (List<?>) value);
            return;
        }
        if (value instanceof String) {
            encode_string(sb, (String) value);
            return;
        }
        if (value instanceof Boolean) {
            sb.append(value);
            return;
        }
        if (value instanceof Number) {
            sb.append(value);
            return;
        }
        // Fallback: treat as string
        encode_string(sb, value.toString());
    }

    private static void encode_map(StringBuilder sb, Map<?, ?> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            encode_string(sb, String.valueOf(e.getKey()));
            sb.append(':');
            encode_value(sb, e.getValue());
        }
        sb.append('}');
    }

    private static void encode_list(StringBuilder sb, List<?> list) {
        sb.append('[');
        boolean first = true;
        for (Object item : list) {
            if (!first) sb.append(',');
            first = false;
            encode_value(sb, item);
        }
        sb.append(']');
    }

    private static void encode_string(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    /** Decode JSON text into a Java value (Map/List/String/Boolean/Number/null). */
    @SuppressWarnings("unchecked")
    public static Object decode(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("empty JSON input");
        }
        Parser p = new Parser(text.trim());
        Object result = p.parse_value();
        p.skip_whitespace();
        if (!p.at_end()) {
            throw new IllegalArgumentException("trailing characters after JSON: " + text);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public static <T> T as_map(Object value) {
        return (T) value;
    }

    @SuppressWarnings("unchecked")
    public static <T> T as_list(Object value) {
        return (T) value;
    }

    public static String as_string(Object value) {
        return String.valueOf(value);
    }

    public static boolean as_boolean(Object value) {
        return Boolean.TRUE.equals(value);
    }

    public static double as_number(Object value) {
        return ((Number) value).doubleValue();
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) { this.s = s; }

        boolean at_end() { return i >= s.length(); }

        char peek() { return s.charAt(i); }

        char next() { return s.charAt(i++); }

        void skip_whitespace() {
            while (!at_end() && Character.isWhitespace(peek())) i++;
        }

        Object parse_value() {
            skip_whitespace();
            if (at_end()) throw new IllegalArgumentException("unexpected end of JSON");
            char c = peek();
            switch (c) {
                case '{' -> { return parse_object(); }
                case '[' -> { return parse_array(); }
                case '"' -> { return parse_string(); }
                case 't', 'f' -> { return parse_boolean(); }
                case 'n' -> { return parse_null(); }
                default -> { return parse_number(); }
            }
        }

        @SuppressWarnings("unchecked")
        private Object parse_object() {
            i++; // '{'
            skip_whitespace();
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            if (!at_end() && peek() == '}') { i++; return map; }
            while (true) {
                skip_whitespace();
                if (at_end() || peek() != '"') throw new IllegalArgumentException("expected string key in object");
                String key = parse_string();
                skip_whitespace();
                if (at_end() || next() != ':') throw new IllegalArgumentException("expected ':' after key");
                Object val = parse_value();
                map.put(key, val);
                skip_whitespace();
                if (at_end()) throw new IllegalArgumentException("unterminated object");
                char c = next();
                if (c == '}') break;
                if (c != ',') throw new IllegalArgumentException("expected ',' or '}' in object");
            }
            return map;
        }

        @SuppressWarnings("unchecked")
        private Object parse_array() {
            i++; // '['
            skip_whitespace();
            java.util.List<Object> list = new java.util.ArrayList<>();
            if (!at_end() && peek() == ']') { i++; return list; }
            while (true) {
                Object val = parse_value();
                list.add(val);
                skip_whitespace();
                if (at_end()) throw new IllegalArgumentException("unterminated array");
                char c = next();
                if (c == ']') break;
                if (c != ',') throw new IllegalArgumentException("expected ',' or ']' in array");
            }
            return list;
        }

        private String parse_string() {
            i++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (!at_end()) {
                char c = next();
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (at_end()) throw new IllegalArgumentException("unterminated escape");
                    char e = next();
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            String hex = s.substring(i, i + 4);
                            i += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        default -> throw new IllegalArgumentException("bad escape \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private Object parse_boolean() {
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            throw new IllegalArgumentException("invalid literal at " + i);
        }

        private Object parse_null() {
            if (s.startsWith("null", i)) { i += 4; return null; }
            throw new IllegalArgumentException("invalid literal at " + i);
        }

        private Object parse_number() {
            int start = i;
            if (peek() == '-') i++;
            while (!at_end() && (Character.isDigit(peek()) || peek() == '.' || peek() == 'e' || peek() == 'E' || peek() == '+' || peek() == '-')) {
                i++;
            }
            String num = s.substring(start, i);
            if (num.contains(".") || num.toLowerCase().contains("e")) {
                return Double.parseDouble(num);
            }
            try {
                return Long.parseLong(num);
            } catch (NumberFormatException e) {
                return Double.parseDouble(num);
            }
        }
    }
}
