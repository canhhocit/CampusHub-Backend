package com.campushub.modules.locker.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class LockerIncidentResolveRequest {
    @NotBlank @Size(max = 1000)
    private String resolutionNote;

    public String getResolutionNote() { return resolutionNote; }
    public void setResolutionNote(String resolutionNote) { this.resolutionNote = resolutionNote; }
}
