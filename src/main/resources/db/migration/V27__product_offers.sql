CREATE TABLE product_offers (
    id BIGSERIAL PRIMARY KEY,
    product_id BIGINT NOT NULL,
    buyer_id BIGINT NOT NULL,
    seller_id BIGINT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    status VARCHAR(20) NOT NULL,
    counter_count INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMP NOT NULL,
    accepted_order_id BIGINT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_offer_product FOREIGN KEY (product_id) REFERENCES products(id),
    CONSTRAINT fk_offer_buyer FOREIGN KEY (buyer_id) REFERENCES users(id),
    CONSTRAINT fk_offer_seller FOREIGN KEY (seller_id) REFERENCES users(id),
    CONSTRAINT fk_offer_order FOREIGN KEY (accepted_order_id) REFERENCES orders(id),
    CONSTRAINT ck_offer_amount CHECK (amount >= 0 AND amount <= 9999999999.99),
    CONSTRAINT ck_offer_counter_count CHECK (counter_count >= 0 AND counter_count <= 2)
);

CREATE INDEX idx_product_offers_product_status ON product_offers(product_id, status);
CREATE INDEX idx_product_offers_buyer_status ON product_offers(buyer_id, status);
CREATE INDEX idx_product_offers_seller_status ON product_offers(seller_id, status);
CREATE INDEX idx_product_offers_expires_status ON product_offers(expires_at, status);
