CREATE TABLE admin_action (
    request_key VARCHAR(128) PRIMARY KEY,
    actor_user_id BIGINT NOT NULL,
    resource VARCHAR(150) NOT NULL,
    command JSONB NOT NULL,
    status VARCHAR(20) NOT NULL CHECK(status IN ('REQUESTED','SUCCEEDED','FAILED')),
    response JSONB,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    last_error VARCHAR(100)
);
CREATE INDEX idx_admin_action_actor ON admin_action(actor_user_id,created_at);
