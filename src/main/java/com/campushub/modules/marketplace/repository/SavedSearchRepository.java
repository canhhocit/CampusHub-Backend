package com.campushub.modules.marketplace.repository;

import com.campushub.common.enums.UserStatus;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.entity.SavedSearch;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SavedSearchRepository extends JpaRepository<SavedSearch, Long> {
    List<SavedSearch> findTop20ByUserUsernameOrderByCreatedAtDescIdDesc(String username);
    long countByUserId(Long userId);
    Optional<SavedSearch> findByIdAndUserUsername(Long id, String username);

    // Keep LIKE wildcards and exact listing-type equality identical to ProductRepository.
    // Compare stored timestamps (rather than Java nanoseconds) on both sides.
    @Query("""
            SELECT DISTINCT s.user.id FROM SavedSearch s, Product p
            WHERE p.id = :productId AND p.status = :productStatus
              AND s.alertsEnabled = true AND s.user.status = :userStatus
              AND s.user.id <> p.owner.id AND s.user.id > :afterUserId
              AND s.createdAt < p.createdAt
              AND (s.categoryId IS NULL OR s.categoryId = p.category.id)
              AND (s.search IS NULL OR LOWER(p.title) LIKE LOWER(CONCAT('%', s.search, '%'))
                   OR (p.description IS NOT NULL AND LOWER(p.description) LIKE LOWER(CONCAT('%', s.search, '%'))))
              AND (s.minPrice IS NULL OR p.price >= s.minPrice)
              AND (s.maxPrice IS NULL OR p.price <= s.maxPrice)
              AND (s.listingType IS NULL OR p.listingType = s.listingType)
              AND (s.lockerId IS NULL OR (p.locker IS NOT NULL AND p.locker.id = s.lockerId))
            ORDER BY s.user.id
            """)
    List<Long> findMatchingRecipientIds(@Param("productId") Long productId,
                                         @Param("productStatus") ProductStatus productStatus,
                                         @Param("userStatus") UserStatus userStatus,
                                         @Param("afterUserId") Long afterUserId, Pageable pageable);
}
