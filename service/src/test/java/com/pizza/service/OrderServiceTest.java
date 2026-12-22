package com.pizza.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pizza.core.LineItem;
import com.pizza.core.Menu;
import com.pizza.core.Order;
import com.pizza.core.OrderException;
import com.pizza.core.Size;
import com.pizza.core.Tip;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.json.JsonMapper;

/** Calls the service directly: an HTTP client that retries would hide errors caused by races. */
@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = "spring.datasource.url=jdbc:h2:mem:service-test")
class OrderServiceTest {
    @Autowired OrderService service;
    @Autowired OrderRepository repository;
    @Autowired JsonMapper json;

    /** n large pizzas: 12.00 each plus 6.5% tax. */
    private static Order larges(int n) {
        return new Order(List.of(new LineItem(Size.LARGE, n, List.of())), Tip.NONE, List.of());
    }

    private static final long ONE = 1278, TWO = 2556, THREE = 3834;

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private PlacedOrder place() {
        return service.submit(newKey(), larges(1), ONE).order();
    }

    private PlacedOrder placeIn(OrderStatus status) {
        String id = place().id();
        if (status == OrderStatus.CANCELLED) {
            return service.cancel(id);
        }
        for (var step : List.of(OrderStatus.STARTED, OrderStatus.READY_FOR_PICKUP, OrderStatus.DELIVERED)) {
            if (step.compareTo(status) <= 0) {
                service.advance(id, step);
            }
        }
        return service.get(id);
    }

    private static void assertRefused(String code, ThrowingCallable call) {
        assertThatThrownBy(call).satisfies(e -> assertThat(codeOf(e)).isEqualTo(code));
    }

    private static String codeOf(Throwable e) {
        return e instanceof ApiException api ? api.code : e instanceof OrderException rule ? rule.code() : e.toString();
    }

    /** Runs the calls at the same moment and returns a status or an error code for each. */
    private static List<String> race(List<Callable<PlacedOrder>> calls) throws Exception {
        var barrier = new CyclicBarrier(calls.size());
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            var futures = new ArrayList<Future<String>>();
            for (var call : calls) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    try {
                        return call.call().status().name();
                    } catch (RuntimeException e) {
                        return codeOf(e);
                    }
                }));
            }
            var results = new ArrayList<String>();
            for (var future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    @Test
    void cancelRacingTheKitchenHasExactlyOneWinner() throws Exception {
        for (int i = 0; i < 200; i++) {
            String id = place().id();
            var result = race(List.of(() -> service.cancel(id), () -> service.advance(id, OrderStatus.STARTED)));
            assertThat(result).isIn(List.of("CANCELLED", "INVALID_TRANSITION"), List.of("NOT_MODIFIABLE", "STARTED"));
            assertThat(service.get(id).status().name()).isIn(result);
        }
    }

    @Test
    void updateRacingTheKitchenNeverChangesAStartedOrder() throws Exception {
        for (int i = 0; i < 200; i++) {
            String id = place().id();
            var cooked = new PlacedOrder[1];
            var result = race(List.of(() -> service.update(id, 1, larges(2), TWO),
                    () -> cooked[0] = service.advance(id, OrderStatus.STARTED)));
            assertThat(result.get(1)).isEqualTo("STARTED");
            assertThat(result.get(0)).isIn("NOT_STARTED", "NOT_MODIFIABLE");
            // What the kitchen was told to cook is what the order says afterwards.
            assertThat(service.get(id)).isEqualTo(cooked[0]);
            assertThat(cooked[0].version()).isEqualTo(result.get(0).equals("NOT_STARTED") ? 2 : 1);
        }
    }

    @Test
    void simultaneousSubmitsWithOneKeyMakeOneOrder() throws Exception {
        for (int i = 0; i < 20; i++) {
            String key = newKey();
            int before = service.all().size();
            var result = race(Stream.<Callable<PlacedOrder>>generate(
                    () -> () -> service.submit(key, larges(1), ONE).order()).limit(8).toList());
            assertThat(result).containsOnly("NOT_STARTED");
            assertThat(service.all()).hasSize(before + 1);
        }
    }

    @Test
    void competingUpdatesHaveOneWinner() throws Exception {
        for (int i = 0; i < 100; i++) {
            String id = place().id();
            var result = race(List.of(() -> service.update(id, 1, larges(2), TWO),
                    () -> service.update(id, 1, larges(3), THREE)));
            assertThat(result).containsExactlyInAnyOrder("NOT_STARTED", "VERSION_CONFLICT");
            assertThat(service.get(id).version()).isEqualTo(2);
        }
    }

    @Test
    void retryReturnsTheOriginalOrderEvenAfterAPriceChange() {
        String key = newKey();
        var first = service.submit(key, larges(1), ONE);
        var menu = Menu.load();
        menu.sizes().put(Size.LARGE, new Menu.SizePrice(9900));
        var afterRestart = new OrderService(repository, menu, json);
        assertThat(first.created()).isTrue();
        assertThat(afterRestart.submit(key, larges(1), ONE))
                .isEqualTo(new OrderService.Submitted(first.order(), false));
        assertRefused("PRICE_MISMATCH", () -> afterRestart.submit(newKey(), larges(1), ONE));
        assertRefused("IDEMPOTENCY_KEY_REUSED", () -> service.submit(key, larges(2), TWO));
    }

    @Test
    void everyPairOfStatuses() {
        for (var from : OrderStatus.values()) {
            for (var to : OrderStatus.values()) {
                if (to == OrderStatus.NOT_STARTED) {
                    continue; // refused outright, see below
                }
                String id = placeIn(from).id();
                Callable<PlacedOrder> move = () ->
                        to == OrderStatus.CANCELLED ? service.cancel(id) : service.advance(id, to);
                if (from == to || from.canMoveTo(to)) {
                    assertThat(move).as(from + " to " + to).satisfies(m -> assertThat(m.call().status()).isEqualTo(to));
                } else {
                    assertThatThrownBy(move::call).as(from + " to " + to).isInstanceOf(ApiException.class);
                    assertThat(service.get(id).status()).isEqualTo(from);
                }
            }
        }
        String id = place().id();
        assertRefused("INVALID_STATUS", () -> service.advance(id, OrderStatus.CANCELLED));
        assertRefused("INVALID_STATUS", () -> service.advance(id, OrderStatus.NOT_STARTED));
        assertRefused("INVALID_STATUS", () -> service.advance(id, null));
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "NOT_STARTED")
    void updatesAreRefusedOnceStarted(OrderStatus status) {
        var order = placeIn(status);
        assertRefused("NOT_MODIFIABLE", () -> service.update(order.id(), 1, larges(2), TWO));
        assertThat(service.get(order.id())).isEqualTo(order);
    }

    @Test
    void aRepeatedUpdateIsAppliedOnceAndALateOneIsRefused() {
        String id = place().id();
        assertThat(service.update(id, 1, larges(2), TWO).version()).isEqualTo(2);
        assertThat(service.update(id, 1, larges(2), TWO).version()).isEqualTo(2);
        assertRefused("VERSION_CONFLICT", () -> service.update(id, 1, larges(3), THREE));
        assertRefused("PRICE_MISMATCH", () -> service.update(id, 2, larges(3), ONE));
        assertThat(service.get(id).order()).isEqualTo(larges(2));
    }

    @Test
    void goingBackToTheOriginalContentsAlsoShutsOutALateUpdate() {
        String id = place().id();
        // An update to two pizzas is stuck in the network. The customer changes back to one and sends that.
        service.update(id, 1, larges(1), ONE);
        assertRefused("VERSION_CONFLICT", () -> service.update(id, 1, larges(2), TWO));
        assertThat(service.get(id).order()).isEqualTo(larges(1));
    }

    @Test
    void theServiceDoesNotTrustTheClient() {
        int before = service.all().size();
        assertRefused("PRICE_MISMATCH", () -> service.submit(newKey(), larges(1), 1L));
        assertRefused("MISSING_TOTAL", () -> service.submit(newKey(), larges(1), null));
        assertRefused("EMPTY_ORDER", () -> service.submit(newKey(), Order.EMPTY, 0L));
        assertRefused("INVALID_QUANTITY", () -> service.submit(newKey(), larges(-1), -ONE));
        var save5 = new Order(larges(1).items(), Tip.NONE, List.of("SAVE5"));
        assertRefused("PROMO_NOT_ELIGIBLE", () -> service.submit(newKey(), save5, ONE));
        assertRefused("INVALID_IDEMPOTENCY_KEY", () -> service.submit("", larges(1), ONE));
        assertRefused("NOT_FOUND", () -> service.get("nope"));
        assertThat(service.all()).hasSize(before);
    }
}
