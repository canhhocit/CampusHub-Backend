package com.campushub.modules.locker.dto;

public class LockerEventSyncRequest {
    private String eventId;
    private String eventType;
    private String compartmentCode;
    private String actionType;
    private Double weightKg;
    private Double initialWeightKg;
    private Long occurredAt;
    private Long otpStep;

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getCompartmentCode() {
        return compartmentCode;
    }

    public void setCompartmentCode(String compartmentCode) {
        this.compartmentCode = compartmentCode;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public Double getWeightKg() {
        return weightKg;
    }

    public void setWeightKg(Double weightKg) {
        this.weightKg = weightKg;
    }

    public Double getInitialWeightKg() {
        return initialWeightKg;
    }

    public void setInitialWeightKg(Double initialWeightKg) {
        this.initialWeightKg = initialWeightKg;
    }

    public Long getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Long occurredAt) {
        this.occurredAt = occurredAt;
    }

    public Long getOtpStep() {
        return otpStep;
    }

    public void setOtpStep(Long otpStep) {
        this.otpStep = otpStep;
    }
}
