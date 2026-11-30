CREATE TABLE queue_order_policy (
    order_id BIGINT PRIMARY KEY REFERENCES orden(id),
    otp_authorized BOOLEAN NOT NULL,
    initial_amount NUMERIC(18,2) NOT NULL CHECK(initial_amount>0)
);
CREATE INDEX idx_order_pending_expiry ON orden(expira_en) WHERE estado_orden='PENDIENTE';
