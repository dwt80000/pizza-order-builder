package com.pizza.service;

import com.pizza.core.Menu;
import com.pizza.core.Order;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController {
    record SubmitRequest(Order order, Long expectedTotalCents) {
        SubmitRequest {
            order = order == null ? Order.EMPTY : order;
        }
    }

    record UpdateRequest(Order order, Long expectedTotalCents, int expectedVersion) {
        UpdateRequest {
            order = order == null ? Order.EMPTY : order;
        }
    }

    record StatusRequest(OrderStatus status) {
    }

    private final OrderService orders;
    private final Menu menu;

    OrderController(OrderService orders, Menu menu) {
        this.orders = orders;
        this.menu = menu;
    }

    @GetMapping("/menu")
    Menu menu() {
        return menu;
    }

    @PostMapping("/orders")
    ResponseEntity<PlacedOrder> submit(@RequestHeader("Idempotency-Key") String key,
                                       @RequestBody SubmitRequest request) {
        var result = orders.submit(key, request.order(), request.expectedTotalCents());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.order());
    }

    @GetMapping("/orders/{id}")
    PlacedOrder get(@PathVariable String id) {
        return orders.get(id);
    }

    @PutMapping("/orders/{id}")
    PlacedOrder update(@PathVariable String id, @RequestBody UpdateRequest request) {
        return orders.update(id, request.expectedVersion(), request.order(), request.expectedTotalCents());
    }

    @PostMapping("/orders/{id}/cancel")
    PlacedOrder cancel(@PathVariable String id) {
        return orders.cancel(id);
    }

    // The restaurant's side.

    @GetMapping("/kitchen/orders")
    List<PlacedOrder> all() {
        return orders.all();
    }

    @PostMapping("/kitchen/orders/{id}/status")
    PlacedOrder advance(@PathVariable String id, @RequestBody StatusRequest request) {
        return orders.advance(id, request.status());
    }
}
