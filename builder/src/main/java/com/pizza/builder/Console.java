package com.pizza.builder;

import com.pizza.core.LineItem;
import com.pizza.core.Menu;
import com.pizza.core.Money;
import com.pizza.core.OrderException;
import com.pizza.core.Quote;
import com.pizza.core.Size;
import com.pizza.core.Tip;
import com.pizza.core.Topping;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Turns one typed command into a call on the session and the text to print. */
public class Console {
    static final String HELP = """
              add QTY SIZE [TOPPING, TOPPING...]   e.g. add 2 large bacon, extra cheese
              qty LINE NUMBER                      change a line's quantity
              size LINE SIZE                       change a line's size
              top LINE TOPPING                     add a topping to a line
              untop LINE TOPPING                   take a topping off a line
              remove LINE                          remove a line
              tip 4.50 | tip 15% | tip none        dollars, or percent of the bill including tax
              promo CODE | unpromo CODE            add or remove a promo code
              menu | show | describe               see the menu, the total, or the written order
              submit                               send the order (safe to repeat after a timeout)
              status [ID] | open ID                check an order, or load one to change it
              update | cancel                      send changes, or cancel, until it is started
              new | help | quit""".indent(2).stripTrailing();

    private final Session session;

    public Console(Session session) {
        this.session = session;
    }

    public String run(String line) {
        String[] words = line.strip().split("\\s+", 2);
        String rest = words.length > 1 ? words[1] : "";
        String[] args = rest.split("\\s+", 2);
        String first = args[0];
        String second = args.length > 1 ? args[1] : "";
        switch (words[0].toLowerCase(Locale.ROOT)) {
            case "add" -> session.add(parseItem(number(first), second));
            case "qty" -> session.change(number(first), i -> new LineItem(i.size(), number(second), i.toppings()));
            case "size" -> session.change(number(first),
                    i -> new LineItem(Size.parse(second), i.quantity(), i.toppings()));
            case "top" -> session.addTopping(number(first), Topping.parse(second));
            case "untop" -> session.removeTopping(number(first), Topping.parse(second));
            case "remove" -> session.remove(number(rest));
            case "tip" -> session.tip(rest.equalsIgnoreCase("none") ? Tip.NONE : Tip.parse(rest));
            case "promo" -> session.addPromo(rest);
            case "unpromo" -> session.removePromo(rest);
            case "new" -> session.startOver();
            case "show" -> { }
            case "open" -> {
                return summary(session.open(rest)) + "\n" + total();
            }
            case "submit" -> {
                return send(session::submit);
            }
            case "update" -> {
                return send(session::update);
            }
            case "cancel" -> {
                return summary(session.cancel());
            }
            case "status" -> {
                return summary(session.status(rest));
            }
            case "describe" -> {
                return session.draft().describe();
            }
            case "menu" -> {
                return menu(session.menu());
            }
            case "help" -> {
                return HELP;
            }
            default -> throw new OrderException("UNKNOWN_COMMAND",
                    "Unknown command '" + words[0] + "'. Type 'help'.");
        }
        return total();
    }

    /** A refusal can bring new prices or remove a promo code. If so, show the new total with it. */
    private String send(Supplier<PlacedOrder> request) {
        Quote before = session.quote();
        try {
            return summary(request.get());
        } catch (RefusedException e) {
            if (session.quote().equals(before)) {
                throw e;
            }
            return "! " + e.getMessage() + "\n" + total();
        }
    }

    private static LineItem parseItem(int quantity, String text) {
        String[] parts = text.split("\\s+", 2);
        var toppings = parts.length < 2 ? List.<Topping>of()
                : Arrays.stream(parts[1].split(",")).filter(t -> !t.isBlank()).map(Topping::parse).toList();
        return new LineItem(Size.parse(parts[0]), quantity, toppings);
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new OrderException("NOT_A_NUMBER", "'" + text + "' is not a whole number.");
        }
    }

    static String menu(Menu menu) {
        String sizes = menu.sizes().entrySet().stream()
                .map(e -> e.getKey().label() + " " + Money.format(e.getValue().priceCents()))
                .collect(Collectors.joining(", "));
        return "Sizes: " + sizes + "\n" + menu.toppingCategories().entrySet().stream()
                .map(c -> "%s toppings (%s%% of the base price each): %s".formatted(c.getKey().label(),
                        c.getValue().rate().movePointRight(2).stripTrailingZeros().toPlainString(),
                        Arrays.stream(Topping.values()).filter(t -> t.category() == c.getKey())
                                .map(Topping::label).collect(Collectors.joining(", "))))
                .collect(Collectors.joining("\n"));
    }

    private String total() {
        Quote quote = session.quote();
        var rows = new LinkedHashMap<String, Long>();
        String[] lines = session.draft().describe().split("\n");
        for (int i = 0; i < quote.lineTotalsCents().size(); i++) {
            rows.put(lines[i], quote.lineTotalsCents().get(i));
        }
        rows.put("Subtotal", quote.subtotalCents());
        quote.discounts().forEach(d -> rows.put("Promo " + d.code(), -d.cents()));
        rows.put("Tax", quote.taxCents());
        rows.put(session.draft().tip() instanceof Tip.Percent p
                ? "Tip (" + p.percent().toPlainString() + "%)" : "Tip", quote.tipCents());
        rows.put("TOTAL", quote.totalCents());

        int width = rows.keySet().stream().mapToInt(String::length).max().orElse(0);
        var out = new StringBuilder();
        rows.forEach((label, cents) ->
                out.append(("  %-" + width + "s  %10s\n").formatted(label, Money.format(cents))));
        session.notices().forEach(notice -> out.append("  Note: ").append(notice).append('\n'));
        PlacedOrder placed = session.placed();
        if (placed != null && !placed.order().equals(session.draft())) {
            out.append(placed.editable()
                    ? "  Note: not sent yet. Type 'update' to change order " + placed.id() + ".\n"
                    : "  Note: order " + placed.id() + " is " + placed.statusLabel()
                    + ", so these changes cannot be sent. Type 'new' to start another order.\n");
        }
        return out.toString().stripTrailing();
    }

    private static String summary(PlacedOrder order) {
        return "Order %s: %s, total %s".formatted(order.id(), order.statusLabel(),
                Money.format(order.quote().totalCents()));
    }
}
