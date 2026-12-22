package com.pizza.core;

import com.pizza.core.promo.PromoEngine;
import com.pizza.core.promo.PromoEngine.Discount;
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
        List<Long> lines = lineTotalsCents(order, menu);
        long subtotal = sum(lines);
        List<Discount> discounts = new PromoEngine(menu.promos())
                .apply(order.promoCodes(), new RuleContext(order, subtotal));
        long discounted = subtotal - sum(discounts.stream().map(Discount::cents).toList());
        long tax = Money.share(menu.taxRate(), discounted);
        long bill = discounted + tax;
        long tip = order.tip().on(bill);
        return new Quote(lines, subtotal, discounts, tax, tip, bill + tip);
    }

    /** What promo conditions look at: pizzas and toppings, before discounts, tax and tip. */
    public static RuleContext promoContext(Order order, Menu menu) {
        return new RuleContext(order, sum(lineTotalsCents(order, menu)));
    }

    private static List<Long> lineTotalsCents(Order order, Menu menu) {
        return order.items().stream().map(item -> unitPriceCents(item, menu) * item.quantity()).toList();
    }

    private static long sum(List<Long> cents) {
        return cents.stream().mapToLong(Long::longValue).sum();
    }

    private static long unitPriceCents(LineItem item, Menu menu) {
        long base = menu.sizes().get(item.size()).priceCents();
        return base + item.toppings().stream().mapToLong(t -> menu.toppingPriceCents(t, base)).sum();
    }
}
