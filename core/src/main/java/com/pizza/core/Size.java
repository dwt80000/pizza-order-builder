package com.pizza.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** The sizes we sell. Their prices are in menu.json. As with {@link Topping}, do not delete one that was ordered. */
public enum Size {
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large");

    private final String label;

    Size(String label) {
        this.label = label;
    }

    @JsonValue
    public String label() {
        return label;
    }

    @JsonCreator
    public static Size parse(String text) {
        return Labels.parse("size", text, values(), Size::label);
    }
}
