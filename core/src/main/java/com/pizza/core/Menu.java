package com.pizza.core;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.pizza.core.promo.PromoRule;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Everything the restaurant can change without changing code. Loaded from menu.json. */
public record Menu(
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal taxRate,
        Map<String, Size> sizes,
        Map<String, Category> toppingCategories,
        Map<String, String> toppings,
        Map<String, PromoRule> promos) {

    public record Size(long priceCents) {
    }

    /** Toppings cost a share of the pizza's base price. */
    public record Category(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rate) {
    }

    /** Fails at startup, not in the middle of an order, if the menu is inconsistent. */
    public Menu {
        toppings.forEach((topping, category) ->
                require(toppingCategories.containsKey(category), topping + " has unknown category " + category));
        promos.forEach((code, rule) -> {
            require(code.equals(code.toUpperCase(Locale.ROOT)), code + " must be upper case");
            require(promos.keySet().containsAll(rule.conflictsWith()), code + " conflicts with an unknown code");
        });
    }

    private static void require(boolean valid, String problem) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid menu: " + problem);
        }
    }

    public static Menu load() {
        try (InputStream in = Menu.class.getResourceAsStream("/menu.json")) {
            return JsonMapper.shared().readValue(in, Menu.class);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read menu.json", e);
        }
    }

    long toppingPriceCents(String topping, long basePriceCents) {
        return Money.share(toppingCategories.get(toppings.get(topping)).rate(), basePriceCents);
    }
}
