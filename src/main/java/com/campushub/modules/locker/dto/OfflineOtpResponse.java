package com.campushub.modules.locker.dto;

import java.time.Instant;

public class OfflineOtpResponse {
    private String code;
    private String compartmentCode;
    private String actionType;
    private Instant expiresAt;
    private long ttlSeconds;

    public OfflineOtpResponse() {}

    public OfflineOtpResponse(String code, String compartmentCode, String actionType, Instant expiresAt, long ttlSeconds) {
        this.code = code;
        this.compartmentCode = compartmentCode;
        this.actionType = actionType;
        this.expiresAt = expiresAt;
        this.ttlSeconds = ttlSeconds;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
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

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public void setTtlSeconds(long ttlSeconds) {
        this.ttlSeconds = ttlSeconds;
    }
}
