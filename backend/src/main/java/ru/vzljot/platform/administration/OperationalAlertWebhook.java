package ru.vzljot.platform.administration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;

final class OperationalAlertWebhook {
    private static final Pattern BEARER_TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]{1,512}={0,2}");
    private static final Set<String> TRANSITIONS = Set.of("OPENED", "RECOVERED");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final URI endpoint;
    private final String authorization;
    private final ObjectMapper json;
    private final HttpClient client;

    OperationalAlertWebhook(String endpoint, String token, ObjectMapper json) {
        this(endpoint, token, json, HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build());
    }

    OperationalAlertWebhook(String endpoint, String token, ObjectMapper json, HttpClient client) {
        this.endpoint = parseEndpoint(endpoint);
        if (token == null || !BEARER_TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("Invalid operational alert webhook token");
        }
        this.authorization = "Bearer " + token;
        this.json = json;
        this.client = client;
    }

    private static URI parseEndpoint(String value) {
        var invalid = new IllegalArgumentException("Invalid operational alert webhook URL");
        if (value == null) {
            throw invalid;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException malformed) {
            throw invalid;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getRawAuthority().endsWith(":") || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw invalid;
        }
        return uri;
    }

    void deliver(UUID id, String code, String transition, Instant createdAt) {
        if (id == null || code == null || !OperationalTelemetry.INCIDENT_CODES.contains(code)
                || transition == null || !TRANSITIONS.contains(transition) || createdAt == null) {
            throw new IllegalArgumentException("Invalid operational alert transition");
        }
        var payload = json.writeValueAsBytes(Map.of(
            "alertId", id.toString(),
            "code", code,
            "transition", transition,
            "createdAt", createdAt.toString()));
        var request = HttpRequest.newBuilder(endpoint)
            .timeout(REQUEST_TIMEOUT)
            .header("Authorization", authorization)
            .header("Idempotency-Key", id.toString())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
            .build();

        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            response.body().close();
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            // Keep receiver and network details out of delivery status and logs.
        }
        throw new IllegalStateException("Operational alert webhook delivery failed");
    }
}
