package com.pizza.core;

/** An order that breaks a menu rule. The code is stable; the message is for the customer. */
public class OrderException extends RuntimeException {
    private final String code;

    public OrderException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
