package com.pizza.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/** Money is a whole number of cents in a long. Rates are BigDecimal. No float or double. */
public final class Money {
    private Money() {
    }

    /** A share of an amount, rounded half up to a whole cent. */
    public static long share(BigDecimal rate, long cents) {
        return rate.multiply(BigDecimal.valueOf(cents)).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    public static String format(long cents) {
        long abs = Math.abs(cents);
        return String.format(Locale.ROOT, "%s$%,d.%02d", cents < 0 ? "-" : "", abs / 100, abs % 100);
    }
}
