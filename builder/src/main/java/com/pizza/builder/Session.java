package com.pizza.builder;

import com.pizza.core.LineItem;
import com.pizza.core.Menu;
import com.pizza.core.Order;
import com.pizza.core.OrderException;
import com.pizza.core.OrderValidator;
import com.pizza.core.Pricing;
import com.pizza.core.Quote;
import com.pizza.core.Tip;
import com.pizza.core.Topping;
import com.pizza.core.promo.PromoEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** One customer's draft and, once sent, the order it belongs to. Knows nothing about the console. */
public class Session {
    private record Pending(String key, ServiceClient.Submission submission) {
    }

    private final ServiceClient client;
    private Menu menu;
    private Order draft = Order.EMPTY;
    private PlacedOrder placed;  // the service's order as this draft last knew it
    private Pending pending;     // a submit that has had no answer yet
    private List<String> notices = List.of();  // promo codes the last change removed, and why

    public Session(ServiceClient client, Menu menu) {
        this.client = client;
        this.menu = menu;
    }

    public Menu menu() {
        return menu;
    }

    public Order draft() {
        return draft;
    }

    public PlacedOrder placed() {
        return placed;
    }

    public List<String> notices() {
        return notices;
    }

    public Quote quote() {
        return Pricing.quote(draft, menu);
    }

    // Editing the draft. An edit that breaks a rule throws and leaves the draft as it was.

    public void add(LineItem item) {
        editItems(items -> items.add(item));
    }

    public void change(int line, UnaryOperator<LineItem> change) {
        editItems(items -> items.set(index(line), change.apply(items.get(index(line)))));
    }

    public void addTopping(int line, Topping topping) {
        change(line, item -> {
            var toppings = new ArrayList<>(item.toppings());
            toppings.add(topping);
            return new LineItem(item.size(), item.quantity(), toppings);
        });
    }

    public void removeTopping(int line, Topping topping) {
        change(line, item -> {
            var toppings = new ArrayList<>(item.toppings());
            if (!toppings.remove(topping)) {
                throw new OrderException("NO_SUCH_TOPPING", "Line " + line + " has no " + topping.label() + ".");
            }
            return new LineItem(item.size(), item.quantity(), toppings);
        });
    }

    public void remove(int line) {
        editItems(items -> items.remove(index(line)));
    }

    public void tip(Tip tip) {
        edit(new Order(draft.items(), tip, draft.promoCodes()));
    }

    public void addPromo(String code) {
        var codes = new ArrayList<>(draft.promoCodes());
        codes.add(code);
        edit(new Order(draft.items(), draft.tip(), codes));
    }

    public void removePromo(String code) {
        var codes = new ArrayList<>(draft.promoCodes());
        if (!codes.removeIf(c -> c.equalsIgnoreCase(code.strip()))) {
            throw new OrderException("NO_SUCH_PROMO", "'" + code + "' is not on this order.");
        }
        edit(new Order(draft.items(), draft.tip(), codes));
    }

    private void editItems(Consumer<List<LineItem>> change) {
        var items = new ArrayList<>(draft.items());
        change.accept(items);
        requireNothingPending();
        accept(new Order(items, draft.tip(), draft.promoCodes()), menu);
    }

    private void edit(Order changed) {
        requireNothingPending();
        OrderValidator.check(changed, menu);
        draft = changed;
        notices = List.of();
    }

    /** Takes over an order, removing promo codes it no longer qualifies for. */
    private void accept(Order order, Menu menu) {
        OrderValidator.checkItems(order);
        var engine = new PromoEngine(menu.promos());
        var context = Pricing.promoContext(order, menu);
        var kept = new ArrayList<String>();
        var removed = new ArrayList<String>();
        for (String code : order.promoCodes()) {
            engine.unmetReason(code, context).ifPresentOrElse(
                    reason -> removed.add(code + " was removed: " + reason
                            + "."),
                    () -> kept.add(code));
        }
        draft = new Order(order.items(), order.tip(), kept);
        this.menu = menu;
        notices = removed;
    }

    private int index(int line) {
        if (line < 1 || line > draft.items().size()) {
            throw new OrderException("NO_SUCH_LINE", "There is no line " + line + " on this order.");
        }
        return line - 1;
    }

    /** Editing now and sending under a new key could create a second order. */
    private void requireNothingPending() {
        if (pending != null) {
            throw new OrderException("SUBMIT_PENDING", "Your last submit got no answer, so the order may already "
                    + "be placed. Type 'submit' to retry it safely first.");
        }
    }

    // Talking to the service.

    /** After no answer, calling this again repeats the identical request under the same key. */
    public PlacedOrder submit() {
        if (placed != null) {
            throw new OrderException("ALREADY_PLACED", "This is already order " + placed.id()
                    + ". Use 'update' to send changes, or 'new' to start over.");
        }
        if (pending == null) {
            requireItems();
            pending = new Pending(UUID.randomUUID().toString(),
                    new ServiceClient.Submission(draft, quote().totalCents()));
        }
        try {
            placed = client.submit(pending.key(), pending.submission());
            pending = null;
            return placed;
        } catch (RefusedException e) {
            pending = null; // a definite no, so nothing was created
            refreshMenuAfter(e);
            throw e;
        }
    }

    public PlacedOrder update() {
        requirePlaced();
        requireItems();
        try {
            placed = client.update(placed.id(), draft, quote().totalCents(), placed.version());
            return placed;
        } catch (RefusedException e) {
            placed = e.currentOr(placed);
            refreshMenuAfter(e);
            if ("VERSION_CONFLICT".equals(e.code())) {
                throw new RefusedException(e.code(), "The restaurant has a different version of this order: an "
                        + "earlier update went through, or it was changed elsewhere. Type 'update' again to replace "
                        + "it with yours, or 'open " + placed.id() + "' to load it.", placed);
            }
            throw e;
        }
    }

    public PlacedOrder cancel() {
        requirePlaced();
        try {
            placed = client.cancel(placed.id());
            return placed;
        } catch (RefusedException e) {
            placed = e.currentOr(placed);
            throw e;
        }
    }

    /**
     * Does not touch {@link #placed}: its version records what the customer's edits started
     * from, and update() needs that to notice changes made elsewhere.
     */
    public PlacedOrder status(String id) {
        if (id.isEmpty()) {
            requirePlaced();
        }
        return client.get(id.isEmpty() ? placed.id() : id);
    }

    public PlacedOrder open(String id) {
        if (id.isBlank()) {
            throw new OrderException("MISSING_ID", "Give the ID of the order to open.");
        }
        requireNothingPending();
        PlacedOrder found = client.get(id);
        accept(found.order(), menu);
        placed = found;
        return found;
    }

    public void startOver() {
        requireNothingPending();
        draft = Order.EMPTY;
        notices = List.of();
        placed = null;
    }

    private void requirePlaced() {
        requireNothingPending();
        if (placed == null) {
            throw new OrderException("NOT_PLACED", "This order has not been sent yet. Use 'submit' first.");
        }
    }

    private void requireItems() {
        if (draft.items().isEmpty()) {
            throw new OrderException("EMPTY_ORDER", "Add at least one pizza before sending the order.");
        }
    }

    private void refreshMenuAfter(RefusedException e) {
        if (!List.of("PRICE_MISMATCH", "PROMO_NOT_ELIGIBLE", "UNKNOWN_PROMO").contains(e.code())) {
            return;
        }
        try {
            accept(draft, client.menu());
        } catch (NoAnswerException | RefusedException unavailable) {
            // Keep the old menu; the next submit is checked by the service again.
        }
    }
}
