package com.pizza.service;

import com.pizza.core.Order;
import com.pizza.core.Quote;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every write is a single statement that carries its own precondition, so the database decides
 * who wins when two requests arrive together. A false result means the precondition failed.
 */
@Repository
class OrderRepository {
    record Submission(String requestHash, PlacedOrder order) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final RowMapper<PlacedOrder> mapper;

    OrderRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.mapper = (row, n) -> new PlacedOrder(row.getString("id"),
                OrderStatus.valueOf(row.getString("status")), row.getInt("version"),
                json.readValue(row.getString("contents"), Order.class),
                json.readValue(row.getString("quote"), Quote.class));
    }

    /** Throws DuplicateKeyException if the idempotency key is taken. */
    void insert(String key, String requestHash, PlacedOrder order) {
        jdbc.sql("""
                        INSERT INTO orders (id, idempotency_key, request_hash, status, version, contents, quote)
                        VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(order.id(), key, requestHash, order.status().name(), order.version(),
                        json.writeValueAsString(order.order()), json.writeValueAsString(order.quote()))
                .update();
    }

    Optional<Submission> findByKey(String key) {
        return jdbc.sql("SELECT * FROM orders WHERE idempotency_key = ?").param(key)
                .query((row, n) -> new Submission(row.getString("request_hash"), mapper.mapRow(row, n)))
                .optional();
    }

    Optional<PlacedOrder> find(String id) {
        return jdbc.sql("SELECT * FROM orders WHERE id = ?").param(id).query(mapper).optional();
    }

    List<PlacedOrder> findAll() {
        return jdbc.sql("SELECT * FROM orders ORDER BY seq").query(mapper).list();
    }

    boolean replaceContents(String id, int expectedVersion, Order order, Quote quote) {
        return jdbc.sql("""
                        UPDATE orders SET contents = :contents, quote = :quote, version = version + 1
                        WHERE id = :id AND version = :version AND status = :status""")
                .param("contents", json.writeValueAsString(order))
                .param("quote", json.writeValueAsString(quote))
                .param("id", id)
                .param("version", expectedVersion)
                .param("status", OrderStatus.NOT_STARTED.name())
                .update() == 1;
    }

    boolean moveTo(String id, OrderStatus target) {
        return jdbc.sql("UPDATE orders SET status = :target WHERE id = :id AND status IN (:sources)")
                .param("target", target.name())
                .param("id", id)
                .param("sources", target.sources().stream().map(Enum::name).toList())
                .update() == 1;
    }
}
