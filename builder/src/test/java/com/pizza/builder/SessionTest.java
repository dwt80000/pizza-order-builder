package com.pizza.builder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.pizza.core.LineItem;
import com.pizza.core.Menu;
import com.pizza.core.Order;
import com.pizza.core.OrderException;
import com.pizza.core.Size;
import com.pizza.core.Tip;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** How the builder copes with replies the real service would rarely give. */
class SessionTest {
    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private int status;
    private String body;
    private long delayMillis;
    private boolean stallInBody;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (stallInBody) {
                exchange.sendResponseHeaders(status, 500);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                return; // the rest never comes
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Session session(Menu menu) {
        return new Session(new ServiceClient("http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofMillis(200)), menu);
    }

    private void reply(int status, String body) {
        this.status = status;
        this.body = body;
    }

    @Test
    void aRealTimeoutIsRetriedAndKeepsTheSubmitPending() {
        reply(200, "{}");
        delayMillis = 400;
        var session = session(Menu.load());
        session.add(new LineItem(Size.LARGE, 1, List.of()));
        assertThatThrownBy(session::submit).isInstanceOf(NoAnswerException.class);
        assertThat(requests).hasValue(3);
        assertThatThrownBy(() -> session.remove(1)).isInstanceOf(OrderException.class);
    }

    @Test
    void tryAgainStatusesKeepTheSubmitPending() {
        for (int retryable : new int[]{408, 429, 503}) {
            reply(retryable, "{}");
            var session = session(Menu.load());
            session.add(new LineItem(Size.LARGE, 1, List.of()));
            assertThatThrownBy(session::submit).isInstanceOf(NoAnswerException.class);
            assertThatThrownBy(() -> session.remove(1)).isInstanceOf(OrderException.class);
        }
    }

    @Test
    void aReplyThatStallsHalfwayDoesNotHangTheBuilder() {
        reply(201, "");
        stallInBody = true;
        var session = session(Menu.load());
        session.add(new LineItem(Size.LARGE, 1, List.of()));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                assertThatThrownBy(session::submit).isInstanceOf(NoAnswerException.class));
        assertThat(requests).hasValue(3);
    }

    @Test
    void aStrangersRefusalDoesNotUnlockAnUnansweredSubmit() {
        reply(503, "");
        var session = session(Menu.load());
        session.add(new LineItem(Size.LARGE, 1, List.of()));
        assertThatThrownBy(session::submit).isInstanceOf(NoAnswerException.class); // may have been saved
        reply(404, "{\"status\": 404}"); // not from our service, so it proves nothing
        assertThatThrownBy(session::submit).isInstanceOf(RefusedException.class);
        assertThatThrownBy(() -> session.remove(1)).isInstanceOf(OrderException.class);
    }

    @Test
    void theServiceAddressIsChecked() {
        for (String bad : List.of("localhost:9090", "", "http://", "ftp://x", "http://x/path")) {
            assertThatThrownBy(() -> new ServiceClient(bad, Duration.ofSeconds(1)))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        reply(200, JsonMapper.shared().writeValueAsString(Menu.load()));
        String address = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        assertThat(new ServiceClient(address, Duration.ofSeconds(1)).menu()).isEqualTo(Menu.load());
    }

    @Test
    void aRefusalWithoutOurErrorCodeIsStillReported() {
        reply(404, "{\"status\": 404}");
        var session = session(Menu.load());
        session.add(new LineItem(Size.LARGE, 1, List.of()));
        assertThatThrownBy(session::submit).isInstanceOf(RefusedException.class).message().isNotBlank();
    }

    @Test
    void openingAnOrderWithAWithdrawnPromoRemovesIt() {
        var full = Menu.load();
        var withoutPromos = new Menu(full.taxRate(), full.sizes(), full.toppingCategories(), Map.of());
        var order = new Order(List.of(new LineItem(Size.LARGE, 1, List.of())), Tip.NONE, List.of("ILOVEPIZZA"));
        reply(200, JsonMapper.shared().writeValueAsString(
                new PlacedOrder("some-id", "NOT_STARTED", "Not Started", 1, order, null)));
        var session = session(withoutPromos);
        session.open("some-id");
        assertThat(session.draft().promoCodes()).isEmpty();
        assertThat(session.notices()).singleElement().asString().contains("ILOVEPIZZA was removed");
    }
}
