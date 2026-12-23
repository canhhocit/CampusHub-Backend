ALTER TABLE payout_requests ADD COLUMN payos_checked_at TIMESTAMP;
CREATE INDEX idx_payout_poll ON payout_requests(status, payos_checked_at);
