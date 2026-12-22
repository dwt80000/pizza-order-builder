package com.pizza.builder;

import com.pizza.core.Menu;
import com.pizza.core.Order;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Talks to the order service. Retrying is safe because every write there is idempotent. */
public class ServiceClient {
    private static final int ATTEMPTS = 3;

    record Submission(Order order, long expectedTotalCents) {
    }

    private record Update(Order order, long expectedTotalCents, int expectedVersion) {
    }

    private record Problem(String code, String detail, PlacedOrder current) {
    }

    private final JsonMapper json = JsonMapper.shared();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String baseUrl;
    private final Duration timeout;

    public ServiceClient(String baseUrl, Duration timeout) {
        this.baseUrl = baseUrl;
        this.timeout = timeout;
    }

    public Menu menu() {
        return call("GET", "/menu", null, Map.of(), Menu.class);
    }

    public PlacedOrder submit(String key, Submission submission) {
        return call("POST", "/orders", submission, Map.of("Idempotency-Key", key), PlacedOrder.class);
    }

    public PlacedOrder get(String id) {
        return call("GET", path(id), null, Map.of(), PlacedOrder.class);
    }

    public PlacedOrder update(String id, Order order, long expectedTotalCents, int expectedVersion) {
        return call("PUT", path(id), new Update(order, expectedTotalCents, expectedVersion), Map.of(),
                PlacedOrder.class);
    }

    public PlacedOrder cancel(String id) {
        return call("POST", path(id) + "/cancel", null, Map.of(), PlacedOrder.class);
    }

    private static String path(String id) {
        return "/orders/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    private <T> T call(String method, String path, Object body, Map<String, String> headers, Class<T> type) {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout)
                .header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody()
                        : BodyPublishers.ofString(json.writeValueAsString(body)));
        headers.forEach(request::header);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                Thread.sleep(200L * attempt);
                HttpResponse<String> response = http.send(request.build(), BodyHandlers.ofString());
                if (response.statusCode() < 300) {
                    return json.readValue(response.body(), type);
                }
                if (response.statusCode() >= 400 && response.statusCode() < 500) {
                    Problem problem = json.readValue(response.body(), Problem.class);
                    throw new RefusedException(problem.code(), problem.detail(), problem.current());
                }
            } catch (IOException | JacksonException unusableReply) {
                // Timed out, cut off or garbled: try again.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new NoAnswerException();
            }
        }
        throw new NoAnswerException();
    }
}
