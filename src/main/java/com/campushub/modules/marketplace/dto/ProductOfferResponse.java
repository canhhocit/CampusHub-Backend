package com.campushub.modules.marketplace.dto;

import com.campushub.modules.marketplace.entity.ProductOfferStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class ProductOfferResponse {
    private Long id;
    private Long productId;
    private String productTitle;
    private Long buyerId;
    private String buyerUsername;
    private Long sellerId;
    private String sellerUsername;
    private BigDecimal amount;
    private ProductOfferStatus status;
    private Integer counterCount;
    private LocalDateTime expiresAt;
    private Long acceptedOrderId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public String getProductTitle() { return productTitle; }
    public void setProductTitle(String productTitle) { this.productTitle = productTitle; }
    public Long getBuyerId() { return buyerId; }
    public void setBuyerId(Long buyerId) { this.buyerId = buyerId; }
    public String getBuyerUsername() { return buyerUsername; }
    public void setBuyerUsername(String buyerUsername) { this.buyerUsername = buyerUsername; }
    public Long getSellerId() { return sellerId; }
    public void setSellerId(Long sellerId) { this.sellerId = sellerId; }
    public String getSellerUsername() { return sellerUsername; }
    public void setSellerUsername(String sellerUsername) { this.sellerUsername = sellerUsername; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public ProductOfferStatus getStatus() { return status; }
    public void setStatus(ProductOfferStatus status) { this.status = status; }
    public Integer getCounterCount() { return counterCount; }
    public void setCounterCount(Integer counterCount) { this.counterCount = counterCount; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public Long getAcceptedOrderId() { return acceptedOrderId; }
    public void setAcceptedOrderId(Long acceptedOrderId) { this.acceptedOrderId = acceptedOrderId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
