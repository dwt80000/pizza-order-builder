package com.pizza.builder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
