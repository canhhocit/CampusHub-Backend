package com.campushub.modules.order.message.repository;

import com.campushub.modules.order.message.entity.OrderMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderMessageRepository extends JpaRepository<OrderMessage, Long> {
    Optional<OrderMessage> findByOrderIdAndSenderIdAndClientMessageId(Long orderId, Long senderId, UUID clientMessageId);

    List<OrderMessage> findByOrderIdAndVisibleTrueOrderByIdDesc(Long orderId, Pageable pageable);

    List<OrderMessage> findByOrderIdAndVisibleTrueAndIdLessThanOrderByIdDesc(Long orderId, Long beforeId, Pageable pageable);

    Optional<OrderMessage> findByIdAndOrderIdAndVisibleTrue(Long id, Long orderId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE OrderMessage m SET m.readAt = CURRENT_TIMESTAMP " +
            "WHERE m.order.id = :orderId AND m.visible = true AND m.sender.id <> :readerId " +
            "AND m.id <= :throughMessageId AND m.readAt IS NULL")
    int markReadThrough(@Param("orderId") Long orderId, @Param("readerId") Long readerId,
                        @Param("throughMessageId") Long throughMessageId);
}
