CREATE TABLE locker_incidents (
    id BIGSERIAL PRIMARY KEY,
    locker_id BIGINT NOT NULL REFERENCES lockers(id) ON DELETE RESTRICT,
    compartment_id BIGINT REFERENCES compartments(id) ON DELETE RESTRICT,
    type VARCHAR(30) NOT NULL CHECK (type IN ('HARDWARE_FAILURE', 'DOOR_JAM', 'SENSOR_FAULT', 'CAPACITY_BLOCKED', 'SECURITY_CONCERN', 'OTHER')),
    severity VARCHAR(10) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    status VARCHAR(10) NOT NULL CHECK (status IN ('OPEN', 'RESOLVED')),
    note TEXT NOT NULL CHECK (CHAR_LENGTH(note) BETWEEN 1 AND 1000),
    resolution_note TEXT CHECK (resolution_note IS NULL OR CHAR_LENGTH(resolution_note) BETWEEN 1 AND 1000),
    resolved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CHECK ((status = 'OPEN' AND resolution_note IS NULL AND resolved_by_user_id IS NULL AND resolved_at IS NULL)
        OR (status = 'RESOLVED' AND resolution_note IS NOT NULL AND resolved_by_user_id IS NOT NULL AND resolved_at IS NOT NULL))
);

CREATE INDEX idx_locker_incidents_history ON locker_incidents(created_at DESC, id DESC);
CREATE INDEX idx_locker_incidents_locker_history ON locker_incidents(locker_id, created_at DESC, id DESC);
CREATE INDEX idx_locker_incidents_open_locker ON locker_incidents(locker_id, created_at DESC, id DESC) WHERE status = 'OPEN';
