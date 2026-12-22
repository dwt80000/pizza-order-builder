package com.pizza.core;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Finds an enum constant by the name customers use, ignoring case and extra spaces. */
final class Labels {
    private Labels() {
    }

    static <E extends Enum<E>> E parse(String what, String text, E[] values, Function<E, String> label) {
        String name = text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return Arrays.stream(values).filter(v -> label.apply(v).equals(name)).findFirst()
                .orElseThrow(() -> new OrderException("UNKNOWN_" + what.toUpperCase(Locale.ROOT),
                        "'%s' is not a %s we offer. Choose from: %s.".formatted(name, what,
                                Arrays.stream(values).map(label).collect(Collectors.joining(", ")))));
    }
}
