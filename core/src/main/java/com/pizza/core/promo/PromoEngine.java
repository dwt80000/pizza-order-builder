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

    public record Result(List<Discount> discounts, List<String> notices) {
        public long totalCents() {
            return discounts.stream().mapToLong(Discount::cents).sum();
        }
    }

    private final Map<String, PromoRule> rules;

    public PromoEngine(Map<String, PromoRule> rules) {
        this.rules = rules;
    }

    /** Rejects unknown, repeated and conflicting codes. A conflict declared by either rule counts. */
    public void check(List<String> codes) {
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
            accepted.add(code);
        }
    }

    /**
     * Every discount is worked out from the same undiscounted subtotal, so the order in which
     * codes were entered cannot change the price. Together they never exceed the subtotal.
     */
    public Result apply(List<String> codes, RuleContext context) {
        var discounts = new ArrayList<Discount>();
        var notices = new ArrayList<String>();
        long remaining = context.subtotalCents();
        for (String code : codes) {
            PromoRule rule = rules.get(code);
            Optional<String> unmet = rule.conditions().stream()
                    .flatMap(condition -> condition.unmetReason(context).stream()).findFirst();
            if (unmet.isPresent()) {
                notices.add(code + " is not applied: " + unmet.get() + ".");
                continue;
            }
            long cents = Math.min(rule.effect().discountCents(context), remaining);
            remaining -= cents;
            discounts.add(new Discount(code, cents));
        }
        return new Result(List.copyOf(discounts), List.copyOf(notices));
    }
}
