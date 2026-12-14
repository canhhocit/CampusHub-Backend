package com.campushub.modules.locker.repository;

import com.campushub.modules.locker.entity.LockerOfflineEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface LockerOfflineEventRepository extends JpaRepository<LockerOfflineEvent, Long> {
    Optional<LockerOfflineEvent> findByEventId(String eventId);
    boolean existsByEventId(String eventId);
}
