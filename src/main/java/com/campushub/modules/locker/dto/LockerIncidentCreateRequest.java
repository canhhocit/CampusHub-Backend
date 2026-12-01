package com.campushub.modules.locker.dto;

import com.campushub.modules.locker.entity.LockerIncidentSeverity;
import com.campushub.modules.locker.entity.LockerIncidentType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public class LockerIncidentCreateRequest {
    @NotNull @Positive
    private Long lockerId;
    @Positive
    private Long compartmentId;
    @NotNull
    private LockerIncidentType type;
    @NotNull
    private LockerIncidentSeverity severity;
    @NotBlank @Size(max = 1000)
    private String note;

    public Long getLockerId() { return lockerId; }
    public void setLockerId(Long lockerId) { this.lockerId = lockerId; }
    public Long getCompartmentId() { return compartmentId; }
    public void setCompartmentId(Long compartmentId) { this.compartmentId = compartmentId; }
    public LockerIncidentType getType() { return type; }
    public void setType(LockerIncidentType type) { this.type = type; }
    public LockerIncidentSeverity getSeverity() { return severity; }
    public void setSeverity(LockerIncidentSeverity severity) { this.severity = severity; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
}
