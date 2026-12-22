package com.pizza.core.promo;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.pizza.core.Money;
import java.util.Optional;

/** When a promo applies. A new kind of condition is a new class listed here. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(@JsonSubTypes.Type(value = Condition.SubtotalOver.class, name = "subtotalOver"))
public interface Condition {

    /** Empty when met, otherwise the reason to show the customer. */
    Optional<String> unmetReason(RuleContext context);

    record SubtotalOver(long cents) implements Condition {
        @Override
        public Optional<String> unmetReason(RuleContext context) {
            return context.subtotalCents() > cents ? Optional.empty()
                    : Optional.of("the order must be over " + Money.format(cents) + " before tax");
        }
    }
}
