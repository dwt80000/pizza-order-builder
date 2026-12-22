package com.pizza.core.promo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.pizza.core.Money;
import java.math.BigDecimal;

/** What a promo takes off. A new kind of effect is a new class listed here. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = Effect.PercentOff.class, name = "percentOff"),
        @JsonSubTypes.Type(value = Effect.AmountOff.class, name = "amountOff")})
public interface Effect {

    long discountCents(RuleContext context);

    record PercentOff(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rate) implements Effect {
        @Override
        public long discountCents(RuleContext context) {
            return Money.share(rate, context.subtotalCents());
        }
    }

    record AmountOff(long cents) implements Effect {
        @Override
        public long discountCents(RuleContext context) {
            return cents;
        }
    }
}
