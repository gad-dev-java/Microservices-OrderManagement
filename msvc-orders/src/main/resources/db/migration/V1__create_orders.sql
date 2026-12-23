CREATE TABLE orders (
    uuid_order UUID PRIMARY KEY,
    uuid_customer UUID NOT NULL,
    order_date VARCHAR(19) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'SENT', 'DELIVERED', 'CANCELED')),
    total_price NUMERIC(19, 2) NOT NULL CHECK (total_price >= 0)
);
-- Customer belongs to another service: intentionally no cross-database foreign key.
