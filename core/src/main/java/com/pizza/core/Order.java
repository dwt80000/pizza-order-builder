package com.pizza.core;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** What the customer wants. It carries no prices; see {@link Pricing}. */
public record Order(List<LineItem> items, Tip tip, List<String> promoCodes) {
    public static final Order EMPTY = new Order(List.of(), Tip.NONE, List.of());

    public Order {
        items = items == null ? List.of() : List.copyOf(items);
        tip = tip == null ? Tip.NONE : tip;
        promoCodes = promoCodes == null ? List.of()
                : promoCodes.stream().map(c -> c == null ? "" : c.strip().toUpperCase(Locale.ROOT)).toList();
    }

    /** Quantity, size and toppings of every line item, in words. */
    public String describe() {
        if (items.isEmpty()) {
            return "Your order is empty.";
        }
        return IntStream.range(0, items.size())
                .mapToObj(i -> (i + 1) + ". " + describe(items.get(i)))
                .collect(Collectors.joining("\n"));
    }

    private static String describe(LineItem item) {
        return "%s %s %s with %s".formatted(item.quantity(), item.size().label(),
                item.quantity() == 1 ? "pizza" : "pizzas",
                item.toppings().isEmpty() ? "no toppings"
                        : item.toppings().stream().map(Topping::label).collect(Collectors.joining(", ")));
    }
}
