package com.promikailamin.procli;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * General-purpose HTTP client for accessing any URL on the internet.
 * Pure JDK: uses java.net.http.HttpClient. Supports GET and POST with
 * configurable timeout and user-agent.
 */
public final class WebClient {

    public record Response(int status_code, String body, Map<String, String> headers) { }

    private final HttpClient http_client;
    private final Duration timeout;
    private final String user_agent;

    public WebClient() {
        this(Duration.ofSeconds(30), "pro_cli/1.0 (pure Java agent CLI)");
    }

    public WebClient(Duration timeout, String user_agent) {
        this.timeout = timeout;
        this.user_agent = user_agent;
        this.http_client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(timeout)
                .build();
    }

    /** Perform an HTTP GET request to the given URL. */
    public Response get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", user_agent)
                .header("Accept", "*/*")
                .GET()
                .timeout(timeout)
                .build();

        HttpResponse<String> response = http_client.send(request,
                HttpResponse.BodyHandlers.ofString());

        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().map().forEach((key, values) -> {
            if (values != null && !values.isEmpty()) {
                headers.put(key, String.join(", ", values));
            }
        });

        return new Response(response.statusCode(), response.body(), headers);
    }

    /** Perform an HTTP POST request with a JSON body. */
    public Response post_json(String url, String json_body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", user_agent)
                .header("Content-Type", "application/json")
                .header("Accept", "*/*")
                .POST(HttpRequest.BodyPublishers.ofString(json_body))
                .timeout(timeout)
                .build();

        HttpResponse<String> response = http_client.send(request,
                HttpResponse.BodyHandlers.ofString());

        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().map().forEach((key, values) -> {
            if (values != null && !values.isEmpty()) {
                headers.put(key, String.join(", ", values));
            }
        });

        return new Response(response.statusCode(), response.body(), headers);
    }

    /** Perform an HTTP POST request with form-encoded body. */
    public Response post_form(String url, Map<String, String> form_params) throws Exception {
        StringBuilder body = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : form_params.entrySet()) {
            if (!first) body.append('&');
            first = false;
            body.append(url_encode(e.getKey())).append('=').append(url_encode(e.getValue()));
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", user_agent)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "*/*")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .timeout(timeout)
                .build();

        HttpResponse<String> response = http_client.send(request,
                HttpResponse.BodyHandlers.ofString());

        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().map().forEach((key, values) -> {
            if (values != null && !values.isEmpty()) {
                headers.put(key, String.join(", ", values));
            }
        });

        return new Response(response.statusCode(), response.body(), headers);
    }

    /** Simple percent-encoding for form values. */
    private static String url_encode(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append(c);
            } else if (c == ' ') {
                sb.append('+');
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((c >> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return sb.toString();
    }
}
