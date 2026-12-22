package com.pizza.service;

import com.pizza.core.Order;
import com.pizza.core.Quote;

/** An order as stored and as returned by the API. The quote is the one agreed when it was sent. */
public record PlacedOrder(String id, OrderStatus status, String statusLabel, int version, Order order, Quote quote) {
    PlacedOrder(String id, OrderStatus status, int version, Order order, Quote quote) {
        this(id, status, status.label(), version, order, quote);
    }

    /** Whether a customer asking for this content and price already has it. */
    boolean matches(Order order, Long totalCents) {
        return this.order.equals(order) && totalCents != null && quote.totalCents() == totalCents;
    }
}
