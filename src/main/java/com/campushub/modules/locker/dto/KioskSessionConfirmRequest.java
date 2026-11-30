package com.campushub.modules.locker.dto;

public class KioskSessionConfirmRequest {
    private Boolean sensorItemDetected;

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
}
