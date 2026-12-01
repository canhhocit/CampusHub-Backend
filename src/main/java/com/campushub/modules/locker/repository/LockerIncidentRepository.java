package com.campushub.modules.locker.repository;

import com.campushub.modules.locker.entity.LockerIncident;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface LockerIncidentRepository extends JpaRepository<LockerIncident, Long>, JpaSpecificationExecutor<LockerIncident> {
}
