package com.pizza.builder;

/** The service gave a definite no. Carries the order's current state when the service sent it. */
public class RefusedException extends RuntimeException {
    private final String code;
    private final transient PlacedOrder current;

    RefusedException(String code, String message, PlacedOrder current) {
        super(message == null ? "The order service refused the request." : message);
        this.code = code == null ? "UNKNOWN" : code; // for example a 404 from some other server
        this.current = current;
    }

    public String code() {
        return code;
    }

    PlacedOrder currentOr(PlacedOrder fallback) {
        return current == null ? fallback : current;
    }
}
