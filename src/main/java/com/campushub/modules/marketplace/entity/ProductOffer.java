package com.campushub.modules.marketplace.entity;

import com.campushub.common.model.BaseEntity;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.user.entity.User;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "product_offers")
public class ProductOffer extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "buyer_id", nullable = false)
    private User buyer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seller_id", nullable = false)
    private User seller;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductOfferStatus status = ProductOfferStatus.PENDING;

    @Column(name = "counter_count", nullable = false)
    private Integer counterCount = 0;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "accepted_order_id")
    private Order acceptedOrder;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    public Product getProduct() { return product; }
    public void setProduct(Product product) { this.product = product; }
    public User getBuyer() { return buyer; }
    public void setBuyer(User buyer) { this.buyer = buyer; }
    public User getSeller() { return seller; }
    public void setSeller(User seller) { this.seller = seller; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public ProductOfferStatus getStatus() { return status; }
    public void setStatus(ProductOfferStatus status) { this.status = status; }
    public Integer getCounterCount() { return counterCount; }
    public void setCounterCount(Integer counterCount) { this.counterCount = counterCount; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public Order getAcceptedOrder() { return acceptedOrder; }
    public void setAcceptedOrder(Order acceptedOrder) { this.acceptedOrder = acceptedOrder; }
}
