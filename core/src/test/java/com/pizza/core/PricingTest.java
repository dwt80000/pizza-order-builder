package com.pizza.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pizza.core.promo.Condition;
import com.pizza.core.promo.Effect;
import com.pizza.core.promo.PromoEngine;
import com.pizza.core.promo.PromoEngine.Discount;
import com.pizza.core.promo.PromoRule;
import com.pizza.core.promo.RuleContext;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class PricingTest {
    private static final Menu MENU = Menu.load();

    private static LineItem item(int quantity, String size, String... toppings) {
        return new LineItem(Size.parse(size), quantity, Stream.of(toppings).map(Topping::parse).toList());
    }

    private static Quote quote(String tip, List<String> promos, LineItem... items) {
        return quote(MENU, tip, promos, items);
    }

    private static Quote quote(Menu menu, String tip, List<String> promos, LineItem... items) {
        var order = new Order(List.of(items), Tip.parse(tip), promos);
        OrderValidator.check(order, menu);
        return Pricing.quote(order, menu);
    }

    private static void assertRefused(String code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(OrderException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    // Expected values are worked out by hand from the brief.

    @ParameterizedTest
    @CsvSource({"small,onions,540", "medium,onions,756", "large,onions,1296",
            "small,bacon,555", "medium,bacon,777", "large,bacon,1332"})
    void toppingsCostAShareOfTheBasePrice(String size, String topping, long cents) {
        assertThat(quote("0", List.of(), item(1, size, topping)).subtotalCents()).isEqualTo(cents);
    }

    @Test
    void fullBill() {
        // 2 x (12.00 + 0.96 + 1.32) = 28.56; 10% = 2.856 -> 2.86; leaves 25.70
        // tax 1.6705 -> 1.67; bill 27.37; 15% tip 4.1055 -> 4.11; total 31.48
        Quote q = quote("15%", List.of("ilovepizza"), item(2, "large", "pepperoni", "bacon"));
        assertThat(q).isEqualTo(new Quote(List.of(2856L), 2856, List.of(new Discount("ILOVEPIZZA", 286)),
                167, 411, 3148));
    }

    @Test
    void taxThatFloatGetsWrong() {
        // $19.00 at 6.5% is exactly 1.235, which rounds to 1.24. Computed in float it is 1.23.
        String[] toppings = {"pepperoni", "sausage", "onions",
                "bacon", "chicken", "garlic", "pineapple", "artichoke hearts", "sun-dried tomatoes"};
        Quote q = quote("0", List.of(), item(2, "small", toppings));
        assertThat(q.subtotalCents()).isEqualTo(1900);
        assertThat(q.taxCents()).isEqualTo(124);
    }

    @Test
    void dollarTipIsNeitherTaxedNorDiscounted() {
        Quote q = quote("$4.50", List.of("ILOVEPIZZA"), item(2, "small"));
        assertThat(q.taxCents()).isEqualTo(59); // 9.00 * 6.5% = 0.585
        assertThat(q.totalCents()).isEqualTo(900 + 59 + 450);
    }

    @Test
    void printedAmountsAlwaysAddUp() {
        for (Size size : Size.values()) {
            for (int quantity : new int[]{1, 3, 7}) {
                for (String tip : List.of("0", "3.33", "18%", "12.75%")) {
                    for (List<String> promos : List.of(List.<String>of(), List.of("SAVE5"), List.of("ILOVEPIZZA"))) {
                        if (quantity == 1 && promos.contains("SAVE5")) {
                            continue; // can be under $20
                        }
                        Quote q = quote(tip, promos, item(quantity, size.label(), "garlic", "onions"), item(1, size.label()));
                        long discounts = q.discounts().stream().mapToLong(Discount::cents).sum();
                        assertThat(q.lineTotalsCents().stream().mapToLong(c -> c).sum()).isEqualTo(q.subtotalCents());
                        assertThat(q.subtotalCents() - discounts + q.taxCents() + q.tipCents())
                                .isEqualTo(q.totalCents());
                    }
                }
            }
        }
    }

    @Test
    void save5NeedsStrictlyMoreThanTwentyDollars() {
        // Exactly $20.00, and neither the tip nor the tax helps to reach the threshold.
        assertRefused("PROMO_NOT_ELIGIBLE", () -> quote("10", List.of("SAVE5"), item(4, "small")));
        Quote above = quote("0", List.of("SAVE5"), item(3, "small"), item(1, "small", "onions"));
        assertThat(above.discounts()).containsExactly(new Discount("SAVE5", 500));
    }

    @Test
    void badPromoCodes() {
        var pizza = item(3, "large");
        assertRefused("PROMO_CONFLICT", () -> quote("0", List.of("SAVE5", "ILOVEPIZZA"), pizza));
        assertRefused("PROMO_CONFLICT", () -> quote("0", List.of("ILOVEPIZZA", "SAVE5"), pizza));
        assertRefused("DUPLICATE_PROMO", () -> quote("0", List.of("SAVE5", "save5 "), pizza));
        assertRefused("UNKNOWN_PROMO", () -> quote("0", List.of("NOPE"), pizza));
    }

    @Test
    void aNewPromoIsDataOnly() {
        String json = JsonMapper.shared().writeValueAsString(MENU).replace("\"promos\":{", """
                "promos":{"PARTY20":{"conditions":[{"type":"subtotalOver","cents":5000}],
                "effect":{"type":"percentOff","rate":"0.20"},"conflictsWith":["SAVE5"]},""");
        Menu menu = JsonMapper.shared().readValue(json, Menu.class);
        Quote q = quote(menu, "0", List.of("PARTY20", "ILOVEPIZZA"), item(5, "large", "onions"));
        assertThat(q.subtotalCents()).isEqualTo(6480);
        assertThat(q.discounts()).containsExactly(new Discount("PARTY20", 1296), new Discount("ILOVEPIZZA", 648));
        // Declared only by PARTY20, enforced whichever comes first.
        assertRefused("PROMO_CONFLICT", () -> quote(menu, "0", List.of("SAVE5", "PARTY20"), item(5, "large")));
        assertRefused("PROMO_CONFLICT", () -> quote(menu, "0", List.of("PARTY20", "SAVE5"), item(5, "large")));
    }

    @Test
    void aSizeOrCategoryWithoutAPriceStopsTheProgramAtStartup() {
        assertThatThrownBy(() -> new Menu(MENU.taxRate(), Map.of(Size.SMALL, new Menu.SizePrice(500)),
                MENU.toppingCategories(), MENU.promos())).hasMessageContaining("every size needs a price");
        assertThatThrownBy(() -> new Menu(MENU.taxRate(), MENU.sizes(), Map.of(), MENU.promos()))
                .hasMessageContaining("every topping category needs a rate");
    }

    @Test
    void aNewKindOfConditionNeedsNoEngineChange() {
        Condition threePizzas = c -> c.order().items().stream().mapToInt(LineItem::quantity).sum() >= 3
                ? Optional.empty() : Optional.of("the order needs three pizzas");
        var engine = new PromoEngine(Map.of("TRIO",
                new PromoRule(List.of(threePizzas), new Effect.AmountOff(300), List.of())));
        var two = new Order(List.of(item(2, "small")), Tip.NONE, List.of("TRIO"));
        var three = new Order(List.of(item(3, "small")), Tip.NONE, List.of("TRIO"));
        assertRefused("PROMO_NOT_ELIGIBLE", () -> engine.check(two.promoCodes(), new RuleContext(two, 1000)));
        var context = new RuleContext(three, 1500);
        engine.check(three.promoCodes(), context);
        assertThat(engine.apply(three.promoCodes(), context)).containsExactly(new Discount("TRIO", 300));
    }

    @Test
    void discountsStopAtZero() {
        var promos = new LinkedHashMap<>(MENU.promos());
        promos.put("HUGE", new PromoRule(List.of(), new Effect.AmountOff(99_999), List.of()));
        var menu = new Menu(MENU.taxRate(), MENU.sizes(), MENU.toppingCategories(), promos);
        assertThat(quote(menu, "0", List.of("HUGE", "ILOVEPIZZA"), item(1, "small")).totalCents()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "abc", "1.234", "1e3", "NaN", "$", "%", "-5%", "101%", "1.234%",
            "1,000", "5$", "$5%", "1000.01"})
    void badTips(String text) {
        assertRefused("INVALID_TIP", () -> Tip.parse(text));
    }

    @Test
    void goodTips() {
        assertThat(Tip.parse(" $4.5 ")).isEqualTo(new Tip.Amount(450));
        assertThat(Tip.parse("15.0%")).isEqualTo(new Tip.Percent(new BigDecimal(15)));
        assertThat(Tip.parse("100%")).isEqualTo(new Tip.Percent(new BigDecimal("1E+2")));
        assertRefused("INVALID_TIP", () -> new Tip.Percent(new BigDecimal("1E+999999999")));
        assertRefused("INVALID_TIP", () -> new Tip.Percent(new BigDecimal("1E-999999999")));
    }

    @Test
    void badItems() {
        assertRefused("UNKNOWN_SIZE", () -> quote("0", List.of(), item(1, "huge")));
        assertRefused("MISSING_SIZE", () -> quote("0", List.of(), new LineItem(null, 1, null)));
        assertRefused("INVALID_QUANTITY", () -> quote("0", List.of(), item(0, "small")));
        assertRefused("INVALID_QUANTITY", () -> quote("0", List.of(), item(101, "small")));
        assertRefused("UNKNOWN_TOPPING", () -> quote("0", List.of(), item(1, "small", "anchovies")));
        assertRefused("DUPLICATE_TOPPING", () -> quote("0", List.of(), item(1, "small", "bacon", " Bacon")));
    }

    @Test
    void moneyLooksTheSameInEveryCountry() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertThat(Money.format(123_456)).isEqualTo("$1,234.56");
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void ordersSurviveJsonAndDescribeThemselves() {
        var order = new Order(List.of(item(2, "Large", "Extra  Cheese", "bacon"), item(1, "small")),
                Tip.parse("100%"), List.of("save5"));
        var mapper = JsonMapper.shared();
        assertThat(mapper.readValue(mapper.writeValueAsString(order), Order.class)).isEqualTo(order);
        assertThat(order.describe()).isEqualTo("""
                1. 2 large pizzas with extra cheese, bacon
                2. 1 small pizza with no toppings""");
        assertThat(Money.format(-123_456)).isEqualTo("-$1,234.56");
    }
}
