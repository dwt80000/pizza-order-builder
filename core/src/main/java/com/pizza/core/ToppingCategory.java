package com.pizza.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Price groups for toppings. Their rates are in menu.json. */
public enum ToppingCategory {
    BASIC("basic"),
    PREMIUM("premium");

    private final String label;

    ToppingCategory(String label) {
        this.label = label;
    }

    @JsonValue
    public String label() {
        return label;
    }

    @JsonCreator
    public static ToppingCategory parse(String text) {
        return Labels.parse("topping category", text, values(), ToppingCategory::label);
    }
}
