package com.campushub.modules.locker.dto;

import com.campushub.modules.locker.entity.LockerIncidentSeverity;
import com.campushub.modules.locker.entity.LockerIncidentStatus;
import com.campushub.modules.locker.entity.LockerIncidentType;

import java.time.LocalDateTime;

public class LockerIncidentResponse {
    private Long id;
    private Long lockerId;
    private Long compartmentId;
    private LockerIncidentType type;
    private LockerIncidentSeverity severity;
    private LockerIncidentStatus status;
    private String note;
    private String resolutionNote;
    private Long resolvedByUserId;
    private LocalDateTime resolvedAt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getLockerId() { return lockerId; }
    public void setLockerId(Long lockerId) { this.lockerId = lockerId; }
    public Long getCompartmentId() { return compartmentId; }
    public void setCompartmentId(Long compartmentId) { this.compartmentId = compartmentId; }
    public LockerIncidentType getType() { return type; }
    public void setType(LockerIncidentType type) { this.type = type; }
    public LockerIncidentSeverity getSeverity() { return severity; }
    public void setSeverity(LockerIncidentSeverity severity) { this.severity = severity; }
    public LockerIncidentStatus getStatus() { return status; }
    public void setStatus(LockerIncidentStatus status) { this.status = status; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getResolutionNote() { return resolutionNote; }
    public void setResolutionNote(String resolutionNote) { this.resolutionNote = resolutionNote; }
    public Long getResolvedByUserId() { return resolvedByUserId; }
    public void setResolvedByUserId(Long resolvedByUserId) { this.resolvedByUserId = resolvedByUserId; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(LocalDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
