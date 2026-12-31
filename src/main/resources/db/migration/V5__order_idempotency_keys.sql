-- The key is claimed before the order exists, so order_id is set later in the same transaction.
CREATE TABLE order_idempotency_keys (
    actor        VARCHAR(128) NOT NULL,
    idem_key     VARCHAR(64)  NOT NULL,
    request_hash CHAR(64)     NOT NULL,
    order_id     BIGINT,
    CONSTRAINT pk_order_idempotency_keys PRIMARY KEY (actor, idem_key),
    CONSTRAINT fk_order_idempotency_keys_order FOREIGN KEY (order_id) REFERENCES orders (id)
);
