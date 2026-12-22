package com.pizza.service;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/** Order states and every allowed move between them. */
public enum OrderStatus {
    NOT_STARTED("Not Started"),
    STARTED("Started"),
    READY_FOR_PICKUP("Ready for Pickup"),
    DELIVERED("Delivered"),
    CANCELLED("Cancelled");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean canMoveTo(OrderStatus target) {
        return switch (this) {
            case NOT_STARTED -> target == STARTED || target == CANCELLED;
            case STARTED -> target == READY_FOR_PICKUP;
            case READY_FOR_PICKUP -> target == DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
    }

    /** The states from which this one can be reached. */
    Set<OrderStatus> sources() {
        var sources = EnumSet.noneOf(OrderStatus.class);
        Arrays.stream(values()).filter(s -> s.canMoveTo(this)).forEach(sources::add);
        return sources;
    }
}
