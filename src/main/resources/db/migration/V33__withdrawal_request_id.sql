ALTER TABLE payout_requests ADD COLUMN request_id UUID;
ALTER TABLE payout_requests ADD COLUMN request_target VARCHAR(48);
ALTER TABLE payout_requests ADD CONSTRAINT uq_payout_user_request UNIQUE (user_id, request_id);
