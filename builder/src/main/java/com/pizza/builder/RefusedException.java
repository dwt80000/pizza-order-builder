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

    /**
     * Whether this proves that no order exists for the key that was sent. A refusal without one of
     * our codes may come from a proxy, and a reused key means that an order does exist.
     */
    boolean provesNothingWasStored() {
        return !code.equals("UNKNOWN") && !code.equals("IDEMPOTENCY_KEY_REUSED");
    }

    PlacedOrder currentOr(PlacedOrder fallback) {
        return current == null ? fallback : current;
    }
}
