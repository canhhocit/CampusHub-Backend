-- V28: Smart Locker Production Upgrade (MQTT TLS, Offline TOTP, Anti-Fraud HX711)

ALTER TABLE lockers
    ADD COLUMN IF NOT EXISTS device_secret_encrypted VARCHAR(512),
    ADD COLUMN IF NOT EXISTS mqtt_online BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS last_seen_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS firmware_version VARCHAR(50);

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS deposit_weight_kg DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS pickup_weight_kg DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS return_weight_kg DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS weight_anomaly_flagged BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS weight_anomaly_reason VARCHAR(500);

CREATE TABLE IF NOT EXISTS locker_offline_events (
    id BIGSERIAL PRIMARY KEY,
    locker_id BIGINT NOT NULL REFERENCES lockers(id) ON DELETE CASCADE,
    event_id VARCHAR(100) NOT NULL UNIQUE,
    event_type VARCHAR(50) NOT NULL,
    compartment_code VARCHAR(20),
    action_type VARCHAR(30),
    weight_kg DOUBLE PRECISION,
    occurred_at TIMESTAMP,
    synced_at TIMESTAMP NOT NULL,
    processed_status VARCHAR(30) NOT NULL,
    detail_json TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_locker_offline_events_locker_id
    ON locker_offline_events(locker_id);
CREATE INDEX IF NOT EXISTS idx_locker_offline_events_event_type
    ON locker_offline_events(event_type);
