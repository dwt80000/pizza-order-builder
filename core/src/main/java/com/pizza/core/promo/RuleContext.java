package com.pizza.core.promo;

import com.pizza.core.Order;

/** The facts a promo rule can look at. The subtotal is before discounts, tax and tip. */
public record RuleContext(Order order, long subtotalCents) {
}
