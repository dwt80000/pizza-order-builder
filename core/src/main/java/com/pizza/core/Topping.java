package com.pizza.core;

import static com.pizza.core.ToppingCategory.BASIC;
import static com.pizza.core.ToppingCategory.PREMIUM;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The toppings we offer. A customer can mix any of them on one pizza.
 *
 * <p>Do not rename or delete one that has been ordered: stored orders refer to it by name.
 */
public enum Topping {
    PEPPERONI("pepperoni", BASIC),
    SAUSAGE("sausage", BASIC),
    EXTRA_CHEESE("extra cheese", BASIC),
    ONIONS("onions", BASIC),
    BLACK_OLIVES("black olives", BASIC),
    GREEN_PEPPERS("green peppers", BASIC),
    BACON("bacon", PREMIUM),
    CHICKEN("chicken", PREMIUM),
    GARLIC("garlic", PREMIUM),
    ARTICHOKE_HEARTS("artichoke hearts", PREMIUM),
    SUN_DRIED_TOMATOES("sun-dried tomatoes", PREMIUM),
    PINEAPPLE("pineapple", PREMIUM);

    private final String label;
    private final ToppingCategory category;

    Topping(String label, ToppingCategory category) {
        this.label = label;
        this.category = category;
    }

    @JsonValue
    public String label() {
        return label;
    }

    public ToppingCategory category() {
        return category;
    }

    @JsonCreator
    public static Topping parse(String text) {
        return Labels.parse("topping", text, values(), Topping::label);
    }
}
