package com.pizza.service;

import com.pizza.core.Quote;
import org.springframework.http.HttpStatus;

/** A refusal that depends on the state of the service, not only on the menu rules. */
class ApiException extends RuntimeException {
    final HttpStatus status;
    final String code;
    final PlacedOrder current;
    final Quote quote;

    private ApiException(HttpStatus status, String code, String message, PlacedOrder current, Quote quote) {
        super(message);
        this.status = status;
        this.code = code;
        this.current = current;
        this.quote = quote;
    }

    static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message, null, null);
    }

    static ApiException notFound(String id) {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "There is no order " + id + ".", null, null);
    }

    static ApiException keyReused() {
        return new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                "This Idempotency-Key was already used for a different order.", null, null);
    }

    static ApiException priceMismatch(Quote quote) {
        return new ApiException(HttpStatus.CONFLICT, "PRICE_MISMATCH",
                "The price has changed. Review the new total and send it again.", null, quote);
    }

    /** A conflict with the order's current state, which is included in the answer. */
    static ApiException conflict(String code, String message, PlacedOrder current) {
        return new ApiException(HttpStatus.CONFLICT, code, message, current, null);
    }
}
