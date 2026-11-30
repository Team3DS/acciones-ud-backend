CREATE TABLE trading_restriction (
    id UUID PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL CHECK(target_type IN ('MARKET','INSTRUMENT')),
    target_code VARCHAR(30) NOT NULL,
    market VARCHAR(30) NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    reason VARCHAR(500) NOT NULL,
    actor_user_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    request_key VARCHAR(128) NOT NULL UNIQUE,
    cancelled_at TIMESTAMPTZ,
    cancelled_by BIGINT,
    CHECK(starts_at<ends_at)
);
CREATE INDEX idx_restriction_active ON trading_restriction(target_type,target_code,market,starts_at,ends_at) WHERE cancelled_at IS NULL;
