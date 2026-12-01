package com.campushub.modules.marketplace.entity;

import com.campushub.common.model.BaseEntity;
import com.campushub.modules.marketplace.dto.SavedSearchRequest;
import com.campushub.modules.user.entity.User;
import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "saved_searches")
public class SavedSearch extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "search_text", length = 200)
    private String search;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(name = "min_price", precision = 12, scale = 2)
    private BigDecimal minPrice;

    @Column(name = "max_price", precision = 12, scale = 2)
    private BigDecimal maxPrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "listing_type", length = 20)
    private ListingType listingType;

    @Column(name = "locker_id")
    private Long lockerId;

    @Column(name = "alerts_enabled", nullable = false)
    private boolean alertsEnabled;

    protected SavedSearch() {}

    public SavedSearch(User user, SavedSearchRequest request) {
        this.user = user;
        this.name = request.name();
        this.search = request.search();
        this.categoryId = request.categoryId();
        this.minPrice = request.minPrice();
        this.maxPrice = request.maxPrice();
        this.listingType = request.listingType();
        this.lockerId = request.lockerId();
        this.alertsEnabled = request.alertsEnabled();
    }

    public User getUser() { return user; }
    public String getName() { return name; }
    public String getSearch() { return search; }
    public Long getCategoryId() { return categoryId; }
    public BigDecimal getMinPrice() { return minPrice; }
    public BigDecimal getMaxPrice() { return maxPrice; }
    public ListingType getListingType() { return listingType; }
    public Long getLockerId() { return lockerId; }
    public boolean isAlertsEnabled() { return alertsEnabled; }
    public void setAlertsEnabled(boolean alertsEnabled) { this.alertsEnabled = alertsEnabled; }
}
