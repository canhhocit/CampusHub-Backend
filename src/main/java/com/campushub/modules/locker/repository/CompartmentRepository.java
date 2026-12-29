package com.campushub.modules.locker.repository;

import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.CompartmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompartmentRepository extends JpaRepository<Compartment, Long> {

    interface LockerCounts {
        Long getLockerId();
        long getTotal();
        long getAvailable();
        long getOccupied();
    }

    @org.springframework.data.jpa.repository.Query("""
            select c.locker.id as lockerId, count(c) as total,
              sum(case when c.status = com.campushub.modules.locker.entity.CompartmentStatus.AVAILABLE then 1 else 0 end) as available,
              sum(case when c.status = com.campushub.modules.locker.entity.CompartmentStatus.OCCUPIED then 1 else 0 end) as occupied
            from Compartment c where c.locker.id in :ids group by c.locker.id
            """)
    List<LockerCounts> countsByLockerIds(@org.springframework.data.repository.query.Param("ids") List<Long> ids);

    boolean existsByLockerIdAndCode(Long lockerId, String code);

    List<Compartment> findByLockerIdOrderByCodeAsc(Long lockerId);

    Optional<Compartment> findByIdAndLockerId(Long id, Long lockerId);

    Optional<Compartment> findByLockerIdAndCode(Long lockerId, String code);

    long countByLockerId(Long lockerId);

    long countByLockerIdAndStatus(Long lockerId, CompartmentStatus status);

    Optional<Compartment> findFirstByLockerIdAndStatus(Long lockerId, CompartmentStatus status);

    @org.springframework.data.jpa.repository.Query("SELECT c FROM Compartment c WHERE c.locker.status = com.campushub.modules.locker.entity.LockerStatus.ACTIVE AND c.status = com.campushub.modules.locker.entity.CompartmentStatus.AVAILABLE ORDER BY c.locker.id ASC, c.code ASC")
    List<Compartment> findAvailableInActiveLockers();

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT c FROM Compartment c WHERE c.id = :id")
    Optional<Compartment> findByIdWithLock(@org.springframework.data.repository.query.Param("id") Long id);

    // Admin dashboard queries
    long countByStatus(CompartmentStatus status);
}
