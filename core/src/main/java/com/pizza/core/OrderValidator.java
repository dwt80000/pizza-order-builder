package com.pizza.core;

import com.pizza.core.promo.PromoEngine;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** The menu rules for an order. The builder and the service both apply them. */
public final class OrderValidator {
    public static final int MAX_QUANTITY = 100;
    public static final int MAX_LINES = 50;

    private OrderValidator() {
    }

    /** An empty order is valid while it is being built; the service refuses it on submission. */
    public static void check(Order order, Menu menu) {
        if (order.items().size() > MAX_LINES) {
            throw new OrderException("TOO_MANY_LINES", "An order can have at most " + MAX_LINES + " lines.");
        }
        order.items().forEach(item -> check(item, menu));
        new PromoEngine(menu.promos()).check(order.promoCodes());
    }

    private static void check(LineItem item, Menu menu) {
        requireOffered("size", item.size(), menu.sizes().keySet());
        if (item.quantity() < 1 || item.quantity() > MAX_QUANTITY) {
            throw new OrderException("INVALID_QUANTITY",
                    "Quantity must be a whole number from 1 to " + MAX_QUANTITY + ".");
        }
        var seen = new HashSet<String>();
        for (String topping : item.toppings()) {
            requireOffered("topping", topping, menu.toppings().keySet());
            if (!seen.add(topping)) {
                throw new OrderException("DUPLICATE_TOPPING", topping + " is already on this pizza.");
            }
        }
    }

    private static void requireOffered(String what, String name, Set<String> offered) {
        if (!offered.contains(name)) {
            throw new OrderException("UNKNOWN_" + what.toUpperCase(Locale.ROOT),
                    "'%s' is not a %s we offer. Choose from: %s.".formatted(name, what, String.join(", ", offered)));
        }
    }
}
