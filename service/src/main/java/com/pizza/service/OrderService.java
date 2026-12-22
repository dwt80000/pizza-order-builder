package com.pizza.service;

import com.pizza.core.Menu;
import com.pizza.core.Order;
import com.pizza.core.OrderException;
import com.pizza.core.OrderValidator;
import com.pizza.core.Pricing;
import com.pizza.core.Quote;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OrderService {
    public record Submitted(PlacedOrder order, boolean created) {
    }

    private final OrderRepository repository;
    private final Menu menu;
    private final JsonMapper json;

    OrderService(OrderRepository repository, Menu menu, JsonMapper json) {
        this.repository = repository;
        this.menu = menu;
        this.json = json;
    }

    /** Creates at most one order per idempotency key, however often it is called. */
    public Submitted submit(String key, Order order, Long expectedTotalCents) {
        if (key.length() < 8 || key.length() > 200) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must have 8 to 200 characters.");
        }
        String hash = hash(order, expectedTotalCents);
        // Look for a replay before validating: a retry must get its order back even if the
        // menu has changed since the first attempt.
        Optional<Submitted> replay = replay(key, hash);
        if (replay.isPresent()) {
            return replay.get();
        }
        Quote quote = price(order, expectedTotalCents);
        // There are no accounts, so the ID must be impossible to guess.
        var placed = new PlacedOrder(UUID.randomUUID().toString(), OrderStatus.NOT_STARTED, 1, order, quote);
        try {
            repository.insert(key, hash, placed);
            return new Submitted(placed, true);
        } catch (DuplicateKeyException sameKeyArrivedFirst) {
            return replay(key, hash).orElseThrow(() -> sameKeyArrivedFirst);
        }
    }

    public PlacedOrder get(String id) {
        return repository.find(id).orElseThrow(() -> ApiException.notFound(id));
    }

    public List<PlacedOrder> all() {
        return repository.findAll();
    }

    /** Replaces the contents of an order that is Not Started and still at the expected version. */
    public PlacedOrder update(String id, int expectedVersion, Order order, Long expectedTotalCents) {
        PlacedOrder current = get(id);
        if (alreadyApplied(current, expectedVersion, order, expectedTotalCents)) {
            return current;
        }
        requireEditable(current);
        requireVersion(current, expectedVersion);
        Quote quote = price(order, expectedTotalCents);
        if (repository.replaceContents(id, expectedVersion, order, quote)) {
            return new PlacedOrder(id, OrderStatus.NOT_STARTED, expectedVersion + 1, order, quote);
        }
        // Something else got in between the read and the write. Find out what.
        current = get(id);
        if (alreadyApplied(current, expectedVersion, order, expectedTotalCents)) {
            return current;
        }
        requireEditable(current);
        throw versionConflict(current);
    }

    public PlacedOrder cancel(String id) {
        if (repository.moveTo(id, OrderStatus.CANCELLED)) {
            return get(id);
        }
        PlacedOrder current = get(id);
        if (current.status() != OrderStatus.CANCELLED) {
            throw tooLate(current);
        }
        return current; // a retry of a cancel that already happened
    }

    /** The caller names the target status, so a retry cannot skip a stage. */
    public PlacedOrder advance(String id, OrderStatus target) {
        if (target == null || target == OrderStatus.NOT_STARTED || target == OrderStatus.CANCELLED) {
            throw ApiException.badRequest("INVALID_STATUS", "status must be STARTED, READY_FOR_PICKUP or DELIVERED.");
        }
        if (repository.moveTo(id, target)) {
            return get(id);
        }
        PlacedOrder current = get(id);
        if (current.status() != target) {
            throw ApiException.conflict("INVALID_TRANSITION", "An order that is %s cannot become %s."
                    .formatted(current.statusLabel(), target.label()), current);
        }
        return current;
    }

    private Quote price(Order order, Long expectedTotalCents) {
        OrderValidator.check(order, menu);
        if (order.items().isEmpty()) {
            throw new OrderException("EMPTY_ORDER", "Add at least one pizza before sending the order.");
        }
        if (expectedTotalCents == null) {
            throw ApiException.badRequest("MISSING_TOTAL", "expectedTotalCents is required.");
        }
        Quote quote = Pricing.quote(order, menu);
        if (quote.totalCents() != expectedTotalCents) {
            throw ApiException.priceMismatch(quote);
        }
        return quote;
    }

    private Optional<Submitted> replay(String key, String hash) {
        return repository.findByKey(key).map(earlier -> {
            if (!earlier.requestHash().equals(hash)) {
                throw ApiException.keyReused();
            }
            return new Submitted(earlier.order(), false);
        });
    }

    /**
     * Whether this is a retry of an update that landed. At the expected version it is a new update,
     * even with the same contents, and must raise the version to shut out older ones still on their way.
     */
    private static boolean alreadyApplied(PlacedOrder current, int expectedVersion, Order order, Long totalCents) {
        return current.version() != expectedVersion && current.status() != OrderStatus.CANCELLED && current.matches(order, totalCents);
    }

    private static void requireEditable(PlacedOrder current) {
        if (current.status() != OrderStatus.NOT_STARTED) {
            throw tooLate(current);
        }
    }

    private static void requireVersion(PlacedOrder current, int expected) {
        if (current.version() != expected) {
            throw versionConflict(current);
        }
    }

    private static ApiException versionConflict(PlacedOrder current) {
        return ApiException.conflict("VERSION_CONFLICT", "This order has changed since you last loaded it.", current);
    }

    private static ApiException tooLate(PlacedOrder current) {
        return ApiException.conflict("NOT_MODIFIABLE",
                "This order is " + current.statusLabel() + " and can no longer be changed or cancelled.", current);
    }

    private String hash(Order order, Long expectedTotalCents) {
        try {
            byte[] request = (json.writeValueAsString(order) + expectedTotalCents).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
