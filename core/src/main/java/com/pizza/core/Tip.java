package com.pizza.core;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** A tip in dollars, or as a percentage of the bill. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = Tip.Amount.class, name = "amount"),
        @JsonSubTypes.Type(value = Tip.Percent.class, name = "percent")})
public sealed interface Tip {
    Tip NONE = new Amount(0);

    long on(long billCents);

    record Amount(long cents) implements Tip {
        static final long MAX_CENTS = 100_000;

        public Amount {
            if (cents < 0 || cents > MAX_CENTS) {
                throw invalid("Tip must be between $0.00 and " + Money.format(MAX_CENTS) + ".");
            }
        }

        @Override
        public long on(long billCents) {
            return cents;
        }
    }

    record Percent(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal percent) implements Tip {
        static final BigDecimal MAX = new BigDecimal(100);

        public Percent {
            if (percent == null || percent.signum() < 0 || percent.compareTo(MAX) > 0
                    || percent.stripTrailingZeros().scale() > 2) {
                throw invalid("Tip percentage must be between 0 and 100, with at most two decimals.");
            }
            percent = new BigDecimal(percent.stripTrailingZeros().toPlainString()); // 15.0 equals 15
        }

        @Override
        public long on(long billCents) {
            return Money.share(percent.movePointLeft(2), billCents);
        }
    }

    Pattern INPUT = Pattern.compile("(\\$?)([0-9]{1,7}(?:\\.[0-9]{1,2})?)\\s*(%?)");

    /** Customer input: "15%" is a percentage; "4", "$4" and "4.50" are dollars. */
    static Tip parse(String text) {
        var match = INPUT.matcher(text.strip());
        if (!match.matches() || (!match.group(1).isEmpty() && !match.group(3).isEmpty())) {
            throw invalid("'" + text + "' is not a tip. Enter dollars like 4.50, or a percentage like 15%.");
        }
        var number = new BigDecimal(match.group(2));
        return match.group(3).isEmpty()
                ? new Amount(number.movePointRight(2).longValueExact())
                : new Percent(number);
    }

    private static OrderException invalid(String message) {
        return new OrderException("INVALID_TIP", message);
    }
}
