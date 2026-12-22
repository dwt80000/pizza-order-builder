package com.pizza.core;

import com.pizza.core.promo.PromoEngine.Discount;
import java.util.List;

/** A priced order. */
public record Quote(List<Long> lineTotalsCents, long subtotalCents, List<Discount> discounts,
                    long taxCents, long tipCents, long totalCents) {
}
