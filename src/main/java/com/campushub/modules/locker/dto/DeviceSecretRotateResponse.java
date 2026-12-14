package com.campushub.modules.locker.dto;

import java.time.LocalDateTime;

public class DeviceSecretRotateResponse {
    private Long lockerId;
    private String lockerCode;
    private String deviceSecretHex;
    private LocalDateTime rotatedAt;

    public DeviceSecretRotateResponse() {}

    public DeviceSecretRotateResponse(Long lockerId, String lockerCode, String deviceSecretHex, LocalDateTime rotatedAt) {
        this.lockerId = lockerId;
        this.lockerCode = lockerCode;
        this.deviceSecretHex = deviceSecretHex;
        this.rotatedAt = rotatedAt;
    }

    public Long getLockerId() {
        return lockerId;
    }

    public void setLockerId(Long lockerId) {
        this.lockerId = lockerId;
    }

    public String getLockerCode() {
        return lockerCode;
    }

    public void setLockerCode(String lockerCode) {
        this.lockerCode = lockerCode;
    }

    public String getDeviceSecretHex() {
        return deviceSecretHex;
    }

    public void setDeviceSecretHex(String deviceSecretHex) {
        this.deviceSecretHex = deviceSecretHex;
    }

    public LocalDateTime getRotatedAt() {
        return rotatedAt;
    }

    public void setRotatedAt(LocalDateTime rotatedAt) {
        this.rotatedAt = rotatedAt;
    }
}
