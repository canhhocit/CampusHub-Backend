package com.campushub.modules.locker.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.locker.dto.LockerIncidentCreateRequest;
import com.campushub.modules.locker.dto.LockerIncidentResolveRequest;
import com.campushub.modules.locker.dto.LockerIncidentResponse;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.entity.LockerIncident;
import com.campushub.modules.locker.entity.LockerIncidentStatus;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerIncidentRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class LockerIncidentService {
    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final LockerIncidentRepository lockerIncidentRepository;
    private final UserRepository userRepository;

    public LockerIncidentService(LockerRepository lockerRepository, CompartmentRepository compartmentRepository,
                                 LockerIncidentRepository lockerIncidentRepository, UserRepository userRepository) {
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.lockerIncidentRepository = lockerIncidentRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public LockerIncidentResponse create(LockerIncidentCreateRequest request) {
        Locker locker = lockerRepository.findById(request.getLockerId())
                .orElseThrow(() -> new AppException(ErrorCode.LOCKER_NOT_FOUND));
        Compartment compartment = null;
        if (request.getCompartmentId() != null) {
            compartment = compartmentRepository.findById(request.getCompartmentId())
                    .orElseThrow(() -> new AppException(ErrorCode.COMPARTMENT_NOT_FOUND));
            if (!compartment.getLocker().getId().equals(locker.getId())) {
                throw new AppException(ErrorCode.COMPARTMENT_DOES_NOT_BELONG_TO_LOCKER);
            }
        }

        LockerIncident incident = new LockerIncident();
        incident.setLocker(locker);
        incident.setCompartment(compartment);
        incident.setType(request.getType());
        incident.setSeverity(request.getSeverity());
        incident.setStatus(LockerIncidentStatus.OPEN);
        incident.setNote(request.getNote().trim());
        return toResponse(lockerIncidentRepository.save(incident));
    }

    @Transactional(readOnly = true)
    public Page<LockerIncidentResponse> list(Long lockerId, LockerIncidentStatus status, Pageable pageable) {
        Specification<LockerIncident> specification = (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (lockerId != null) {
                predicates.add(builder.equal(root.get("locker").get("id"), lockerId));
            }
            if (status != null) {
                predicates.add(builder.equal(root.get("status"), status));
            }
            return builder.and(predicates.toArray(new Predicate[0]));
        };
        return lockerIncidentRepository.findAll(specification, pageable).map(this::toResponse);
    }

    @Transactional
    public LockerIncidentResponse resolve(Long id, LockerIncidentResolveRequest request, String username) {
        LockerIncident incident = lockerIncidentRepository.findById(id)
                .orElseThrow(() -> new AppException(ErrorCode.LOCKER_INCIDENT_NOT_FOUND));
        if (incident.getStatus() == LockerIncidentStatus.RESOLVED) {
            return toResponse(incident);
        }
        User resolver = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        incident.setStatus(LockerIncidentStatus.RESOLVED);
        incident.setResolutionNote(request.getResolutionNote().trim());
        incident.setResolvedByUserId(resolver.getId());
        incident.setResolvedAt(LocalDateTime.now());
        return toResponse(lockerIncidentRepository.save(incident));
    }

    private LockerIncidentResponse toResponse(LockerIncident incident) {
        LockerIncidentResponse response = new LockerIncidentResponse();
        response.setId(incident.getId());
        response.setLockerId(incident.getLocker().getId());
        response.setCompartmentId(incident.getCompartment() == null ? null : incident.getCompartment().getId());
        response.setType(incident.getType());
        response.setSeverity(incident.getSeverity());
        response.setStatus(incident.getStatus());
        response.setNote(incident.getNote());
        response.setResolutionNote(incident.getResolutionNote());
        response.setResolvedByUserId(incident.getResolvedByUserId());
        response.setResolvedAt(incident.getResolvedAt());
        response.setCreatedAt(incident.getCreatedAt());
        return response;
    }
}
