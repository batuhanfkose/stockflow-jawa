package com.stockflow.orders;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Claims live in the order's transaction, so a failed order releases its key. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class IdempotencyKeys {

    record Claim(String requestHash, long orderId) {
    }

    private final JdbcTemplate jdbc;

    public IdempotencyKeys(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // While another transaction holds the same key, this waits for it to commit or roll back.
    boolean claim(String actor, String key, String requestHash) {
        return jdbc.update("INSERT INTO order_idempotency_keys (actor, idem_key, request_hash) "
                + "VALUES (?, ?, ?) ON CONFLICT DO NOTHING", actor, key, requestHash) == 1;
    }

    Claim find(String actor, String key) {
        return jdbc.queryForObject(
                "SELECT request_hash, order_id FROM order_idempotency_keys WHERE actor = ? AND idem_key = ?",
                (rs, rowNumber) -> new Claim(rs.getString("request_hash"), rs.getLong("order_id")),
                actor, key);
    }

    void complete(String actor, String key, long orderId) {
        jdbc.update("UPDATE order_idempotency_keys SET order_id = ? WHERE actor = ? AND idem_key = ?",
                orderId, actor, key);
    }
}
