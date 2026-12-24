package com.campushub.modules.dispute.repository;

import com.campushub.modules.dispute.entity.DisputeNote;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DisputeNoteRepository extends JpaRepository<DisputeNote, Long> {
    java.util.List<DisputeNote> findByDisputeIdOrderById(Long disputeId);
    java.util.Optional<DisputeNote> findByDisputeIdAndAuthorAndRequestKey(Long disputeId, String author, String key);
}
