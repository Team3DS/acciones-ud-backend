CREATE INDEX idx_execution_reporting_period ON ejecucion_orden(ejecutada_en,id);
CREATE TABLE commission_admin_request (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    actor_user_id BIGINT NOT NULL,
    market VARCHAR(30) NOT NULL,
    rate NUMERIC(7,4) NOT NULL CHECK(rate>=0 AND rate<=1),
    reason VARCHAR(500) NOT NULL,
    commission_id BIGINT NOT NULL REFERENCES configuracion_comision(id),
    created_at TIMESTAMPTZ NOT NULL
);
