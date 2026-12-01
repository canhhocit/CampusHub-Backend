CREATE TABLE saved_searches (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL CHECK (LENGTH(TRIM(name)) > 0),
    search_text VARCHAR(200),
    category_id BIGINT REFERENCES categories(id),
    min_price DECIMAL(12,2) CHECK (min_price >= 0),
    max_price DECIMAL(12,2) CHECK (max_price >= 0),
    listing_type VARCHAR(20) CHECK (listing_type IN ('SALE', 'RENT', 'BOTH')),
    locker_id BIGINT REFERENCES lockers(id),
    alerts_enabled BOOLEAN NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CHECK (min_price IS NULL OR max_price IS NULL OR min_price <= max_price),
    CHECK (NULLIF(TRIM(search_text), '') IS NOT NULL OR category_id IS NOT NULL
           OR min_price IS NOT NULL OR max_price IS NOT NULL OR listing_type IS NOT NULL OR locker_id IS NOT NULL)
);

CREATE INDEX idx_saved_searches_user_created ON saved_searches(user_id, created_at DESC, id DESC);
CREATE INDEX idx_saved_searches_alert_users ON saved_searches(user_id, created_at) WHERE alerts_enabled = TRUE;
