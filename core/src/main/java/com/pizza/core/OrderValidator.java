package com.pizza.core;

import com.pizza.core.promo.PromoEngine;
import java.util.EnumSet;

/** The menu rules for an order. The builder and the service both apply them. */
public final class OrderValidator {
    public static final int MAX_QUANTITY = 100;
    public static final int MAX_LINES = 50;

    private OrderValidator() {
    }

    /** An empty order is valid while it is being built; the service refuses it on submission. */
    public static void check(Order order, Menu menu) {
        checkItems(order);
        new PromoEngine(menu.promos()).check(order.promoCodes(), Pricing.promoContext(order, menu));
    }

    public static void checkItems(Order order) {
        if (order.items().size() > MAX_LINES) {
            throw new OrderException("TOO_MANY_LINES", "An order can have at most " + MAX_LINES + " lines.");
        }
        order.items().forEach(OrderValidator::check);
    }

    private static void check(LineItem item) {
        if (item.size() == null) {
            throw new OrderException("MISSING_SIZE", "Every pizza needs a size.");
        }
        if (item.quantity() < 1 || item.quantity() > MAX_QUANTITY) {
            throw new OrderException("INVALID_QUANTITY",
                    "Quantity must be a whole number from 1 to " + MAX_QUANTITY + ".");
        }
        var seen = EnumSet.noneOf(Topping.class);
        for (Topping topping : item.toppings()) {
            if (!seen.add(topping)) {
                throw new OrderException("DUPLICATE_TOPPING", topping.label() + " is already on this pizza.");
            }
        }
    }
}
