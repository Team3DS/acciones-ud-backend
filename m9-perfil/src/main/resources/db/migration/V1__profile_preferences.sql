CREATE TABLE profile_preferences (
    user_id BIGINT PRIMARY KEY CHECK(user_id > 0),
    markets JSONB NOT NULL DEFAULT '[]'::jsonb,
    sectors JSONB NOT NULL DEFAULT '[]'::jsonb,
    default_order_type VARCHAR(10) NOT NULL DEFAULT 'MARKET' CHECK(default_order_type IN ('MARKET','LIMIT')),
    daily_order_limit INTEGER CHECK(daily_order_limit BETWEEN 1 AND 10000),
    second_otp_threshold NUMERIC(14,2) CHECK(second_otp_threshold > 0),
    zone_id VARCHAR(80) NOT NULL,
    version BIGINT NOT NULL CHECK(version >= 1),
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK(jsonb_typeof(markets)='array'),
    CHECK(jsonb_typeof(sectors)='array')
);
