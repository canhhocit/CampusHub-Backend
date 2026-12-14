package com.campushub.modules.order.dto;

import java.time.LocalDateTime;

public class OrderDetailResponse extends OrderResponse {

    private LocalDateTime pickupDeadline;
    private Integer pickupAttempts;
    private LocalDateTime depositAt;
    private LocalDateTime pickedUpAt;
    private LocalDateTime cancelledAt;
    private String rejectionReason;
    private Long version;
    private LocalDateTime returnDepositAt;
    private LocalDateTime returnPickedUpAt;
    private String pickupCode;
    private Double depositWeightKg;
    private Double pickupWeightKg;
    private Double returnWeightKg;
    private boolean weightAnomalyFlagged;
    private String weightAnomalyReason;

    public LocalDateTime getPickupDeadline() {
        return pickupDeadline;
    }

    public void setPickupDeadline(LocalDateTime pickupDeadline) {
        this.pickupDeadline = pickupDeadline;
    }

    public Integer getPickupAttempts() {
        return pickupAttempts;
    }

    public void setPickupAttempts(Integer pickupAttempts) {
        this.pickupAttempts = pickupAttempts;
    }

    public LocalDateTime getDepositAt() {
        return depositAt;
    }

    public void setDepositAt(LocalDateTime depositAt) {
        this.depositAt = depositAt;
    }

    public LocalDateTime getPickedUpAt() {
        return pickedUpAt;
    }

    public void setPickedUpAt(LocalDateTime pickedUpAt) {
        this.pickedUpAt = pickedUpAt;
    }

    public LocalDateTime getCancelledAt() {
        return cancelledAt;
    }

    public void setCancelledAt(LocalDateTime cancelledAt) {
        this.cancelledAt = cancelledAt;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public void setRejectionReason(String rejectionReason) {
        this.rejectionReason = rejectionReason;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public LocalDateTime getReturnDepositAt() {
        return returnDepositAt;
    }

    public void setReturnDepositAt(LocalDateTime returnDepositAt) {
        this.returnDepositAt = returnDepositAt;
    }

    public LocalDateTime getReturnPickedUpAt() {
        return returnPickedUpAt;
    }

    public void setReturnPickedUpAt(LocalDateTime returnPickedUpAt) {
        this.returnPickedUpAt = returnPickedUpAt;
    }

    public String getPickupCode() {
        return pickupCode;
    }

    public void setPickupCode(String pickupCode) {
        this.pickupCode = pickupCode;
    }

    public Double getDepositWeightKg() {
        return depositWeightKg;
    }

    public void setDepositWeightKg(Double depositWeightKg) {
        this.depositWeightKg = depositWeightKg;
    }

    public Double getPickupWeightKg() {
        return pickupWeightKg;
    }

    public void setPickupWeightKg(Double pickupWeightKg) {
        this.pickupWeightKg = pickupWeightKg;
    }

    public Double getReturnWeightKg() {
        return returnWeightKg;
    }

    public void setReturnWeightKg(Double returnWeightKg) {
        this.returnWeightKg = returnWeightKg;
    }

    public boolean isWeightAnomalyFlagged() {
        return weightAnomalyFlagged;
    }

    public void setWeightAnomalyFlagged(boolean weightAnomalyFlagged) {
        this.weightAnomalyFlagged = weightAnomalyFlagged;
    }

    public String getWeightAnomalyReason() {
        return weightAnomalyReason;
    }

    public void setWeightAnomalyReason(String weightAnomalyReason) {
        this.weightAnomalyReason = weightAnomalyReason;
    }
}
