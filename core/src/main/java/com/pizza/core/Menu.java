package com.pizza.core;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.pizza.core.promo.PromoRule;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Prices, rates and promo codes, loaded from menu.json. What we sell is in {@link Size} and {@link Topping}. */
public record Menu(
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal taxRate,
        Map<Size, SizePrice> sizes,
        Map<ToppingCategory, CategoryRate> toppingCategories,
        Map<String, PromoRule> promos) {

    public record SizePrice(long priceCents) {
    }

    /** Toppings cost a share of the pizza's base price. */
    public record CategoryRate(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rate) {
    }

    /** Fails at startup, not in the middle of an order, if the menu is inconsistent. */
    public Menu {
        require(sizes.keySet().containsAll(List.of(Size.values())), "every size needs a price");
        require(toppingCategories.keySet().containsAll(List.of(ToppingCategory.values())),
                "every topping category needs a rate");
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

    long toppingPriceCents(Topping topping, long basePriceCents) {
        return Money.share(toppingCategories.get(topping.category()).rate(), basePriceCents);
    }
}
