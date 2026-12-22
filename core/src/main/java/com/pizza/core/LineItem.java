package com.pizza.core;

import java.util.List;

/** One kind of pizza and how many. Toppings are kept in menu order, so equal requests compare equal. */
public record LineItem(Size size, int quantity, List<Topping> toppings) {
    public LineItem {
        toppings = toppings == null ? List.of() : List.copyOf(toppings).stream().sorted().toList();
    }
}
