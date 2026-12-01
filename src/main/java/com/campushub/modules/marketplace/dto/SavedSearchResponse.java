package com.campushub.modules.marketplace.dto;

import com.campushub.modules.marketplace.entity.ListingType;
import com.campushub.modules.marketplace.entity.SavedSearch;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record SavedSearchResponse(Long id, String name, String search, Long categoryId,
                                  BigDecimal minPrice, BigDecimal maxPrice, ListingType listingType,
                                  Long lockerId, boolean alertsEnabled, LocalDateTime createdAt) {
    public static SavedSearchResponse from(SavedSearch saved) {
        return new SavedSearchResponse(saved.getId(), saved.getName(), saved.getSearch(),
                saved.getCategoryId(), saved.getMinPrice(), saved.getMaxPrice(), saved.getListingType(),
                saved.getLockerId(), saved.isAlertsEnabled(), saved.getCreatedAt());
    }
}
