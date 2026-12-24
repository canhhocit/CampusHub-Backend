ALTER TABLE orders
 ADD COLUMN inspection_hours integer NOT NULL DEFAULT 24,
 ADD COLUMN inspection_deadline timestamptz,
 ADD COLUMN inspection_closed_at timestamptz,
 ADD COLUMN overdue_alerted boolean NOT NULL DEFAULT false,
 ADD COLUMN collection_alerted boolean NOT NULL DEFAULT false,
 ADD COLUMN compensation numeric(12,2) NOT NULL DEFAULT 0 CHECK(compensation >= 0 AND compensation <= deposit_amount);
CREATE INDEX orders_inspection_due ON orders(inspection_deadline) WHERE inspection_closed_at IS NULL;
ALTER TABLE order_disputes
 ADD COLUMN response_until timestamptz,
 ADD COLUMN proposal_by varchar(255),
 ADD COLUMN proposal_version integer NOT NULL DEFAULT 0,
 ADD COLUMN proposal_resolution varchar(50),
 ADD COLUMN proposal_note text,
 ADD COLUMN proposed_compensation numeric(12,2) NOT NULL DEFAULT 0,
 ADD COLUMN verified_damage numeric(12,2) NOT NULL DEFAULT 0,
 ADD COLUMN lost boolean NOT NULL DEFAULT false,
 ADD COLUMN release_requested boolean NOT NULL DEFAULT false,
 ADD COLUMN proposed_order_status varchar(50);

CREATE TABLE dispute_notes (
 id bigserial primary key, dispute_id bigint NOT NULL REFERENCES order_disputes(id),
 author varchar(255) NOT NULL, body text NOT NULL, recorded_at timestamptz NOT NULL,
 image bytea, media_type varchar(32), request_key varchar(100),
 unique(dispute_id, author, request_key)
);
CREATE INDEX dispute_notes_case ON dispute_notes(dispute_id, id);


CREATE TABLE treasury_lock (id integer primary key);
INSERT INTO treasury_lock VALUES (1);

-- Each action is immutable. The latest action per request is its current state.
CREATE TABLE treasury_events (
 id bigserial PRIMARY KEY,
 ticket varchar(64) NOT NULL,
 kind varchar(20) NOT NULL,
 state varchar(20) NOT NULL,
 amount numeric(20,2) NOT NULL CHECK (amount >= 0),
 destination varchar(180) NOT NULL,
 actor varchar(255) NOT NULL,
 originator varchar(255) NOT NULL,
 reason text NOT NULL,
 external_ref varchar(100) UNIQUE,
 request_key varchar(100) UNIQUE NOT NULL,
 fingerprint varchar(64) NOT NULL,
 recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX treasury_ticket_history ON treasury_events(ticket,id DESC);
CREATE VIEW treasury_latest AS
 SELECT DISTINCT ON(ticket) * FROM treasury_events ORDER BY ticket, id DESC;

-- A row represents a balanced pair. Backfill references original events only.
CREATE TABLE finance_entries (
 source_key text PRIMARY KEY,
 order_id bigint,
 debit varchar(32) NOT NULL,
 credit varchar(32) NOT NULL,
 amount numeric(20,2) NOT NULL CHECK(amount>0),
 recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CHECK(debit<>credit)
);
CREATE INDEX finance_entry_order ON finance_entries(order_id);
CREATE INDEX finance_entry_time ON finance_entries(recorded_at DESC,source_key);

CREATE FUNCTION post_receipt(o orders) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 IF o.payment_status IN ('PAID','REFUNDED') THEN
  INSERT INTO finance_entries
    SELECT 'order:'||o.id||':'||part, o.id,'CASH',part,amount,COALESCE(o.payment_paid_at,o.created_at)
    FROM (VALUES ('PRICE',o.price_snapshot),('DEPOSIT',o.deposit_amount)) parts(part,amount)
    WHERE amount>0 ON CONFLICT DO NOTHING;
 END IF;
END $$;
CREATE FUNCTION post_wallet(t wallet_transactions) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
 o orders;
 prefix text := 'wallet:'||t.id||':';
BEGIN
 SELECT * INTO o FROM orders WHERE id=t.order_id;
 IF t.type='ORDER_PAYOUT' THEN
   INSERT INTO finance_entries
    SELECT prefix||part,o.id,dr,cr,amount,t.created_at FROM (VALUES
     ('net','PRICE','USER_WALLET',t.amount-o.compensation),
     ('fee','PRICE','REVENUE',o.platform_fee),
     ('damage','DEPOSIT','USER_WALLET',o.compensation)
    ) parts(part,dr,cr,amount) WHERE amount>0 ON CONFLICT DO NOTHING;
 ELSIF t.type='ORDER_REFUND' THEN
   INSERT INTO finance_entries
    SELECT prefix||part,o.id,part,'USER_WALLET',amount,t.created_at
    FROM (VALUES ('PRICE',o.price_snapshot),('DEPOSIT',o.deposit_amount)) parts(part,amount)
    WHERE amount>0 ON CONFLICT DO NOTHING;
 ELSIF t.type='DEPOSIT_REFUND' AND t.amount>0 THEN
   INSERT INTO finance_entries VALUES(prefix||'deposit',t.order_id,'DEPOSIT','USER_WALLET',t.amount,t.created_at) ON CONFLICT DO NOTHING;
 ELSIF t.type='WITHDRAWAL' AND t.amount<>0 THEN
   INSERT INTO finance_entries VALUES(prefix||'freeze',NULL,'USER_WALLET','FROZEN',abs(t.amount),t.created_at) ON CONFLICT DO NOTHING;
 ELSIF t.type='WITHDRAWAL_REFUND' AND t.amount>0 THEN
   INSERT INTO finance_entries VALUES(prefix||'unfreeze',NULL,'FROZEN','USER_WALLET',t.amount,t.created_at) ON CONFLICT DO NOTHING;
 END IF;
END $$;
CREATE FUNCTION post_payout(p payout_requests) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 IF p.status='COMPLETED' AND p.amount>0 THEN
   INSERT INTO finance_entries VALUES('payout:'||p.id,NULL,'FROZEN','CASH',p.amount,COALESCE(p.processed_at,p.created_at)) ON CONFLICT DO NOTHING;
 END IF;
END $$;
CREATE FUNCTION post_finance_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='orders' THEN PERFORM post_receipt(NEW);
 ELSIF TG_TABLE_NAME='wallet_transactions' THEN PERFORM post_wallet(NEW);
 ELSIF TG_TABLE_NAME='payout_requests' THEN PERFORM post_payout(NEW);
 ELSIF NEW.kind='WITHDRAWAL' AND NEW.state='PAID' THEN
   INSERT INTO finance_entries VALUES('treasury:'||NEW.ticket,NULL,'REVENUE','CASH',NEW.amount,NEW.recorded_at);
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER receipt_post AFTER INSERT OR UPDATE OF payment_status ON orders FOR EACH ROW EXECUTE FUNCTION post_finance_event();
CREATE TRIGGER wallet_post AFTER INSERT ON wallet_transactions FOR EACH ROW EXECUTE FUNCTION post_finance_event();
CREATE TRIGGER payout_post AFTER INSERT OR UPDATE OF status ON payout_requests FOR EACH ROW EXECUTE FUNCTION post_finance_event();
CREATE TRIGGER treasury_post AFTER INSERT ON treasury_events FOR EACH ROW EXECUTE FUNCTION post_finance_event();

DO $$ BEGIN
 PERFORM post_receipt(o) FROM orders o;
 PERFORM post_wallet(t) FROM wallet_transactions t;
 PERFORM post_payout(p) FROM payout_requests p;
END $$;
CREATE FUNCTION deny_ledger_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Accounting records are append-only'; END $$;
CREATE TRIGGER immutable_finance BEFORE UPDATE OR DELETE ON finance_entries FOR EACH ROW EXECUTE FUNCTION deny_ledger_mutation();
CREATE TRIGGER immutable_treasury BEFORE UPDATE OR DELETE ON treasury_events FOR EACH ROW EXECUTE FUNCTION deny_ledger_mutation();
