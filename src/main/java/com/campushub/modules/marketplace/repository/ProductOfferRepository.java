package com.campushub.modules.marketplace.repository;

import com.campushub.modules.marketplace.entity.ProductOffer;
import com.campushub.modules.marketplace.entity.ProductOfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ProductOfferRepository extends JpaRepository<ProductOffer, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM ProductOffer o WHERE o.id = :id")
    Optional<ProductOffer> findByIdWithLock(@Param("id") Long id);

    @Query("SELECT o FROM ProductOffer o WHERE o.buyer.id = :userId")
    Page<ProductOffer> findByBuyerId(@Param("userId") Long userId, Pageable pageable);

    @Query("SELECT o FROM ProductOffer o WHERE o.seller.id = :userId")
    Page<ProductOffer> findBySellerId(@Param("userId") Long userId, Pageable pageable);

    @EntityGraph(attributePaths = "acceptedOrder")
    java.util.List<ProductOffer> findAllByProductId(Long productId);

    @Query("SELECT COUNT(o) > 0 FROM ProductOffer o WHERE o.product.id = :productId " +
            "AND o.buyer.id = :buyerId AND o.status IN :active")
    boolean existsActiveOffer(@Param("productId") Long productId,
                              @Param("buyerId") Long buyerId,
                              @Param("active") java.util.Collection<ProductOfferStatus> active);
}
