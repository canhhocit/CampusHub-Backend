CREATE TABLE order_messages (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    sender_id BIGINT NOT NULL REFERENCES users(id),
    body TEXT NOT NULL CHECK (CHAR_LENGTH(body) BETWEEN 1 AND 1000),
    client_message_id UUID NOT NULL,
    visible BOOLEAN NOT NULL DEFAULT TRUE,
    read_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_order_messages_order_sender_client UNIQUE (order_id, sender_id, client_message_id)
);

CREATE INDEX idx_order_messages_order_id_desc ON order_messages(order_id, id DESC) WHERE visible = TRUE;
CREATE INDEX idx_order_messages_order_recipient_unread ON order_messages(order_id, sender_id, id) WHERE visible = TRUE AND read_at IS NULL;
