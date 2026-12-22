package com.pizza.builder;

import com.pizza.core.Order;
import com.pizza.core.Quote;

/** The builder's view of an order held by the service. */
public record PlacedOrder(String id, String status, String statusLabel, int version, Order order, Quote quote) {
    boolean editable() {
        return "NOT_STARTED".equals(status);
    }
}
