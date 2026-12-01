package com.campushub.modules.locker.controller;

import com.campushub.common.model.PageRequests;
import com.campushub.modules.locker.dto.LockerIncidentCreateRequest;
import com.campushub.modules.locker.dto.LockerIncidentResolveRequest;
import com.campushub.modules.locker.dto.LockerIncidentResponse;
import com.campushub.modules.locker.entity.LockerIncidentStatus;
import com.campushub.modules.locker.service.LockerIncidentService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/locker-incidents")
@PreAuthorize("hasRole('ADMIN')")
public class LockerIncidentController {
    private final LockerIncidentService lockerIncidentService;

    public LockerIncidentController(LockerIncidentService lockerIncidentService) {
        this.lockerIncidentService = lockerIncidentService;
    }

    @PostMapping
    public ResponseEntity<LockerIncidentResponse> create(@Valid @RequestBody LockerIncidentCreateRequest request) {
        return new ResponseEntity<>(lockerIncidentService.create(request), HttpStatus.CREATED);
    }

    @GetMapping
    public ResponseEntity<Page<LockerIncidentResponse>> list(
            @RequestParam(required = false) Long lockerId,
            @RequestParam(required = false) LockerIncidentStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequests.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(lockerIncidentService.list(lockerId, status, pageable));
    }

    @PatchMapping("/{id}/resolve")
    public ResponseEntity<LockerIncidentResponse> resolve(@PathVariable Long id,
                                                           @Valid @RequestBody LockerIncidentResolveRequest request,
                                                           Authentication authentication) {
        return ResponseEntity.ok(lockerIncidentService.resolve(id, request, authentication.getName()));
    }
}
