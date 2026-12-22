package com.pizza.core.promo;

import com.pizza.core.OrderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Evaluates promo rules. It knows no particular code, condition or effect. */
public final class PromoEngine {
    public record Discount(String code, long cents) {
    }

    private final Map<String, PromoRule> rules;

    public PromoEngine(Map<String, PromoRule> rules) {
        this.rules = rules;
    }

    /**
     * Rejects codes that are unknown, repeated, conflicting, or whose conditions are not met.
     * A conflict declared by either rule counts.
     */
    public void check(List<String> codes, RuleContext context) {
        var accepted = new ArrayList<String>();
        for (String code : codes) {
            if (!rules.containsKey(code)) {
                throw new OrderException("UNKNOWN_PROMO", "'" + code + "' is not a valid promo code.");
            }
            for (String other : accepted) {
                if (other.equals(code)) {
                    throw new OrderException("DUPLICATE_PROMO", code + " is already on this order.");
                }
                if (rules.get(code).conflictsWith().contains(other)
                        || rules.get(other).conflictsWith().contains(code)) {
                    throw new OrderException("PROMO_CONFLICT",
                            "%s cannot be combined with %s. Remove %s first to use %s."
                                    .formatted(code, other, other, code));
                }
            }
            unmetReason(code, context).ifPresent(reason -> {
                throw new OrderException("PROMO_NOT_ELIGIBLE", code + " cannot be used: " + reason + ".");
            });
            accepted.add(code);
        }
    }

    /** Empty when the code can be used, otherwise the first reason it cannot. */
    public Optional<String> unmetReason(String code, RuleContext context) {
        if (!rules.containsKey(code)) {
            return Optional.of("it is no longer offered");
        }
        return rules.get(code).conditions().stream()
                .flatMap(condition -> condition.unmetReason(context).stream()).findFirst();
    }

    /**
     * The discounts for codes that {@link #check} accepts. Each is worked out from the same
     * undiscounted subtotal, so the order in which codes were entered cannot change the price.
     * Together they never exceed the subtotal.
     */
    public List<Discount> apply(List<String> codes, RuleContext context) {
        var discounts = new ArrayList<Discount>();
        long remaining = context.subtotalCents();
        for (String code : codes) {
            long cents = Math.min(rules.get(code).effect().discountCents(context), remaining);
            remaining -= cents;
            discounts.add(new Discount(code, cents));
        }
        return List.copyOf(discounts);
    }
}
