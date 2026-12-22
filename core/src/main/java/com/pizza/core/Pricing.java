package com.pizza.core;

import com.pizza.core.promo.PromoEngine;
import com.pizza.core.promo.RuleContext;
import java.util.List;

/**
 * The only place an order total is calculated. The builder uses it for the running total and
 * the service uses it to decide the charge.
 *
 * <p>Each printed amount is rounded half up to a cent when it is calculated, and later steps
 * use the rounded value, so the printed lines always add up to the printed total.
 */
public final class Pricing {
    private Pricing() {
    }

    /** Prices an order that {@link OrderValidator} accepts. */
    public static Quote quote(Order order, Menu menu) {
        List<Long> lines = order.items().stream()
                .map(item -> unitPriceCents(item, menu) * item.quantity()).toList();
        long subtotal = lines.stream().mapToLong(Long::longValue).sum();
        var promos = new PromoEngine(menu.promos()).apply(order.promoCodes(), new RuleContext(order, subtotal));
        long discounted = subtotal - promos.totalCents();
        long tax = Money.share(menu.taxRate(), discounted);
        long bill = discounted + tax;
        long tip = order.tip().on(bill);
        return new Quote(lines, subtotal, promos.discounts(), tax, tip, bill + tip, promos.notices());
    }

    private static long unitPriceCents(LineItem item, Menu menu) {
        long base = menu.sizes().get(item.size()).priceCents();
        return base + item.toppings().stream().mapToLong(t -> menu.toppingPriceCents(t, base)).sum();
    }
}
