package com.campushub.modules.marketplace.dto;

import com.campushub.modules.marketplace.entity.ListingType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record SavedSearchRequest(
        @NotBlank @Size(max = 80) String name,
        @Size(max = 200)
        @Schema(description = "Case-insensitive title/description SQL LIKE search; % and _ remain wildcards. Outer whitespace is trimmed; internal whitespace is significant, as in marketplace search.")
        String search,
        @Positive Long categoryId,
        @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal minPrice,
        @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal maxPrice,
        ListingType listingType,
        @Positive Long lockerId,
        @NotNull Boolean alertsEnabled) {

    public SavedSearchRequest {
        name = canonicalize(name);
        // Internal whitespace is significant to marketplace LIKE matching.
        search = search == null || search.isBlank() ? null : search.trim();
    }

    private static String canonicalize(String value) {
        if (value == null) return null;
        String normalized = value.replaceAll("(?U)\\s+", " ").trim();
        return normalized.isEmpty() ? null : normalized;
    }

    @AssertTrue(message = "At least one meaningful search filter is required")
    public boolean isFiltered() {
        return (search != null && !search.replaceAll("(?U)[%_\\s]", "").isEmpty())
                || categoryId != null || minPrice != null || maxPrice != null
                || listingType != null || lockerId != null;
    }

    @AssertTrue(message = "Minimum price must not exceed maximum price")
    public boolean isPriceRangeValid() {
        return minPrice == null || maxPrice == null || minPrice.compareTo(maxPrice) <= 0;
    }
}
