package com.pizza.core;

import java.util.List;
import java.util.Locale;

/** One kind of pizza and how many. Names are normalized, so equal requests compare equal. */
public record LineItem(String size, int quantity, List<String> toppings) {
    public LineItem {
        size = normalize(size);
        toppings = toppings == null ? List.of()
                : toppings.stream().map(LineItem::normalize).sorted().toList();
    }

    static String normalize(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
