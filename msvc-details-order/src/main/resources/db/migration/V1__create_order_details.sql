CREATE TABLE order_details (
    uuid_detail UUID PRIMARY KEY,
    uuid_order UUID NOT NULL,
    uuid_product UUID NOT NULL,
    amount INTEGER NOT NULL CHECK (amount > 0),
    unit_price NUMERIC(19, 2) NOT NULL CHECK (unit_price >= 0)
);
-- Orders and products belong to other services: intentionally no cross-database foreign keys.
