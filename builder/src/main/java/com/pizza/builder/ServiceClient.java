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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
        if (!baseUrl.matches("https?://[^/\\s]+/*")) {
            throw new IllegalArgumentException("The service address must look like http://127.0.0.1:8080, not " + baseUrl);
        }
        this.baseUrl = baseUrl.replaceAll("/+$", "");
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

    /** HttpRequest.timeout stops counting once the headers arrive. This limits the whole reply. */
    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException, TimeoutException {
        var reply = http.sendAsync(request, BodyHandlers.ofString());
        try {
            return reply.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } finally {
            reply.cancel(true); // no effect if it has completed
        }
    }

    /** 408 and 429 mean "try again", like a 5xx, so they must not end a pending submit. */
    private static boolean isDefiniteRefusal(int status) {
        return status >= 400 && status < 500 && status != 408 && status != 429;
    }

    private <T> T call(String method, String path, Object body, Map<String, String> headers, Class<T> type) {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody()
                        : BodyPublishers.ofString(json.writeValueAsString(body)));
        headers.forEach(request::header);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                Thread.sleep(200L * attempt);
                HttpResponse<String> response = send(request.build());
                if (response.statusCode() < 300) {
                    return json.readValue(response.body(), type);
                }
                if (isDefiniteRefusal(response.statusCode())) {
                    Problem problem = json.readValue(response.body(), Problem.class);
                    throw new RefusedException(problem.code(), problem.detail(), problem.current());
                }
            } catch (IOException | TimeoutException | JacksonException unusableReply) {
                // Timed out, cut off or garbled: try again.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new NoAnswerException();
            }
        }
        throw new NoAnswerException();
    }
}
