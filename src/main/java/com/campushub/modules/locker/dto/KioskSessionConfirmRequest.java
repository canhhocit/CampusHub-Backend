package com.campushub.modules.locker.dto;

public class KioskSessionConfirmRequest {
    private Boolean sensorItemDetected;
    private Double weightKg;
    private Boolean weightStable;
    private Double initialWeightKg;

    public KioskSessionConfirmRequest() {}

    public KioskSessionConfirmRequest(Boolean sensorItemDetected) {
        this.sensorItemDetected = sensorItemDetected;
    }

    public Boolean getSensorItemDetected() {
        return sensorItemDetected;
    }

    public void setSensorItemDetected(Boolean sensorItemDetected) {
        this.sensorItemDetected = sensorItemDetected;
    }

    public Double getWeightKg() {
        return weightKg;
    }

    public void setWeightKg(Double weightKg) {
        this.weightKg = weightKg;
    }

    public Boolean getWeightStable() {
        return weightStable;
    }

    public void setWeightStable(Boolean weightStable) {
        this.weightStable = weightStable;
    }

    public Double getInitialWeightKg() {
        return initialWeightKg;
    }

    public void setInitialWeightKg(Double initialWeightKg) {
        this.initialWeightKg = initialWeightKg;
    }
}
