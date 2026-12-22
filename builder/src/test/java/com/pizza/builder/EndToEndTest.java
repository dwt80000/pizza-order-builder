package com.pizza.builder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pizza.core.Menu;
import com.pizza.core.Money;
import com.pizza.core.OrderException;
import com.pizza.core.Size;
import com.pizza.service.DropResponsesFilter;
import com.pizza.service.OrderService;
import com.pizza.service.OrderStatus;
import com.pizza.service.ServiceApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/** The real builder against the real service over HTTP. */
@SpringBootTest(classes = ServiceApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:end-to-end")
class EndToEndTest {
    @LocalServerPort int port;
    @Autowired OrderService service;
    @Autowired DropResponsesFilter network;

    private Session session;
    private Console console;
    private int ordersBefore;

    @BeforeEach
    void open() {
        session = newSession(Menu.load());
        console = new Console(session);
        ordersBefore = service.all().size();
    }

    private Session newSession(Menu menu) {
        return new Session(new ServiceClient("http://127.0.0.1:" + port, Duration.ofSeconds(5)), menu);
    }

    private int newOrders() {
        return service.all().size() - ordersBefore;
    }

    private void assertRefused(String code, String command) {
        assertThatThrownBy(() -> console.run(command)).satisfies(e -> assertThat(
                e instanceof RefusedException r ? r.code() : ((OrderException) e).code()).isEqualTo(code));
    }

    @Test
    void theTotalShownIsTheTotalCharged() {
        String shown = "";
        for (String command : new String[]{"add 2 large bacon, extra cheese", "add 1 medium garlic", "tip 18%",
                "promo save5", "size 2 small", "top 2 onions", "untop 1 bacon", "qty 2 3"}) {
            shown = console.run(command);
        }
        console.run("submit");
        var stored = service.get(session.placed().id());
        assertThat(shown).endsWith(Money.format(stored.quote().totalCents()));
        assertThat(stored.order()).isEqualTo(session.draft());
    }

    @Test
    void aLostReplyIsRetriedWithoutASecondOrder() {
        console.run("add 1 large");
        network.dropNext(2);
        console.run("submit");
        assertThat(newOrders()).isEqualTo(1);
    }

    @Test
    void aCustomerRetryAfterEveryReplyWasLostFindsTheSameOrder() {
        console.run("add 1 large");
        network.dropNext(3);
        assertThatThrownBy(() -> console.run("submit")).isInstanceOf(NoAnswerException.class);
        assertThat(newOrders()).isEqualTo(1);
        // Changing the order now and sending it afresh is how duplicates would happen.
        assertRefused("SUBMIT_PENDING", "qty 1 2");
        assertRefused("SUBMIT_PENDING", "new");
        console.run("submit");
        assertThat(newOrders()).isEqualTo(1);
        console.run("qty 1 2");
        network.dropNext(2);
        console.run("update");
        assertThat(session.placed().version()).isEqualTo(2);
        network.dropNext(2);
        assertThat(console.run("cancel")).contains("Cancelled");
    }

    @Test
    void aPriceChangeIsShownBeforeAnythingIsCharged() {
        var outdated = Menu.load();
        outdated.sizes().put(Size.LARGE, new Menu.SizePrice(1100));
        session = newSession(outdated);
        console = new Console(session);
        assertThat(console.run("add 1 large")).endsWith("$11.72");
        assertThat(console.run("submit")).contains("The price has changed").endsWith("$12.78");
        assertThat(newOrders()).isZero();
        assertThat(console.run("submit")).endsWith("$12.78");
    }

    @Test
    void anEditFromAnotherDeviceIsNotSilentlyOverwritten() {
        console.run("add 1 large");
        console.run("submit");
        var other = new Console(newSession(Menu.load()));
        other.run("open " + session.placed().id());
        other.run("qty 1 2");
        other.run("update");
        console.run("qty 1 3");
        console.run("status"); // looking at the order must not hide the conflict
        assertRefused("VERSION_CONFLICT", "update");
        console.run("update"); // the customer was told, and insists
        assertThat(service.get(session.placed().id()).order()).isEqualTo(session.draft());
    }

    @Test
    void nothingCanBeChangedOnceTheKitchenStarts() {
        console.run("add 1 large");
        console.run("submit");
        service.advance(session.placed().id(), OrderStatus.STARTED);
        assertThat(console.run("status")).contains("Started");
        assertRefused("NOT_MODIFIABLE", "cancel");
        assertThat(console.run("qty 1 2")).contains("cannot be sent");
        assertRefused("NOT_MODIFIABLE", "update");
    }

    @Test
    void save5IsRefusedUnderTheThresholdAndMustBeEnteredAgain() {
        console.run("add 1 large bacon, onions"); // $14.28
        assertRefused("PROMO_NOT_ELIGIBLE", "promo SAVE5");
        assertThat(console.run("qty 1 2")).doesNotContain("SAVE5"); // $28.56, but not entered again yet
        assertThat(console.run("promo SAVE5")).contains("-$5.00");
        assertThat(console.run("qty 1 1")).contains("SAVE5 was removed").doesNotContain("-$5.00");
        assertThat(console.run("qty 1 2")).doesNotContain("SAVE5");
        assertThat(session.draft().promoCodes()).isEmpty();
    }

    @Test
    void badCommandsLeaveTheDraftAlone() {
        console.run("add 1 large");
        var before = session.draft();
        for (String bad : new String[]{"add two large", "add 1", "add", "qty 9 1", "qty 1 0", "size 1 huge",
                "top 1 anchovies", "untop 1 bacon", "remove x", "tip abc", "tip", "promo NOPE", "unpromo SAVE5", "open",
                "dance"}) {
            assertThatThrownBy(() -> console.run(bad)).as(bad).isInstanceOf(OrderException.class);
        }
        assertThat(session.draft()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[]", "null", "{\"order\": 5}", "{\"oops\": 1}",
            "{\"order\": {\"items\": [{\"size\": \"large\", \"quantity\": 1.5}]}, \"expectedTotalCents\": 1278}",
            "{\"order\": {\"items\": [null]}, \"expectedTotalCents\": 0}",
            "{\"order\": {\"items\": [{\"size\": \"large\", \"quantity\": 1, \"toppings\": [null]}]}}",
            "{\"order\": {\"items\": [], \"tip\": {\"type\": \"card\"}}, \"expectedTotalCents\": 0}"})
    void malformedRequestsAreTheCallersFault(String body) throws Exception {
        assertThat(post(body, "a-good-key").statusCode()).isBetween(400, 422);
        assertThat(newOrders()).isZero();
    }

    @Test
    void ruleViolationsInTheRequestBodyKeepTheirMessage() throws Exception {
        var badTip = post("{\"order\": {\"items\": [], \"tip\": {\"type\": \"amount\", \"cents\": -1}}}", "a-good-key");
        assertThat(badTip.statusCode()).isEqualTo(422);
        assertThat(badTip.body()).contains("INVALID_TIP", "Tip must be between");
        var badSize = post("{\"order\": {\"items\": [{\"size\": \"huge\", \"quantity\": 1}]}}", "a-good-key");
        assertThat(badSize.statusCode()).isEqualTo(422);
        assertThat(badSize.body()).contains("UNKNOWN_SIZE", "small, medium, large");
        assertThat(post("{}", null).statusCode()).isEqualTo(400);
    }

    @Test
    void aStatusMustBeNamedNotNumbered() throws Exception {
        console.run("add 1 large");
        console.run("submit");
        String id = session.placed().id();
        assertThat(post("/kitchen/orders/" + id + "/status", "{\"status\": 1}", null).statusCode()).isEqualTo(400);
        assertThat(service.get(id).status()).isEqualTo(OrderStatus.NOT_STARTED);
    }

    private HttpResponse<String> post(String body, String key) throws Exception {
        return post("/orders", body, key);
    }

    private HttpResponse<String> post(String path, String body, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        try (var http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
