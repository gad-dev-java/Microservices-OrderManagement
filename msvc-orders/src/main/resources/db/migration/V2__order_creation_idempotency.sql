-- Reservations, order INSERT and response snapshot commit in ONE local transaction.
-- If the process fails before commit, PostgreSQL rolls back the reservation too.
CREATE TABLE order_creation_requests (
    customer_uuid UUID NOT NULL,
    idempotency_key VARCHAR(128) COLLATE "C" NOT NULL,
    order_uuid UUID REFERENCES orders(uuid_order),
    response_json TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (customer_uuid, idempotency_key),
    CHECK (idempotency_key ~ '^[A-Za-z0-9._:-]{1,128}$'),
    CHECK ((order_uuid IS NULL) = (response_json IS NULL))
);

-- No automatic expiry: a delayed retry must not silently create another order.
