package com.pizza.core.promo;

import java.util.List;
import java.util.Objects;

/** One promo code as data: every condition must hold for the effect to apply. */
public record PromoRule(List<Condition> conditions, Effect effect, List<String> conflictsWith) {
    public PromoRule {
        conditions = conditions == null ? List.of() : List.copyOf(conditions);
        Objects.requireNonNull(effect, "a promo needs an effect");
        conflictsWith = conflictsWith == null ? List.of() : List.copyOf(conflictsWith);
    }
}
