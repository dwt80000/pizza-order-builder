package com.pizza.core;

import com.pizza.core.promo.PromoEngine.Discount;
import java.util.List;

/** A priced order. Notices explain promo codes that are on the order but not in effect. */
public record Quote(List<Long> lineTotalsCents, long subtotalCents, List<Discount> discounts,
                    long taxCents, long tipCents, long totalCents, List<String> notices) {
}
