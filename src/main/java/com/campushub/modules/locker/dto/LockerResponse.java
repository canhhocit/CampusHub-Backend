package com.campushub.modules.locker.dto;

import com.campushub.modules.locker.entity.LockerStatus;
import java.io.Serializable;
import java.time.LocalDateTime;

public class LockerResponse implements Serializable {
    private Long id;
    private String code;
    private String name;
    private String location;
    private LockerStatus status;
    private Double latitude;
    private Double longitude;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private long totalCompartments;
    private long availableCompartments;
    private long occupiedCompartments;
    private boolean mqttOnline;
    private LocalDateTime lastSeenAt;
    private String firmwareVersion;
    private boolean hasDeviceSecret;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public LockerStatus getStatus() {
        return status;
    }

    public void setStatus(LockerStatus status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public long getTotalCompartments() {
        return totalCompartments;
    }

    public void setTotalCompartments(long totalCompartments) {
        this.totalCompartments = totalCompartments;
    }

    public long getAvailableCompartments() {
        return availableCompartments;
    }

    public void setAvailableCompartments(long availableCompartments) {
        this.availableCompartments = availableCompartments;
    }

    public long getOccupiedCompartments() {
        return occupiedCompartments;
    }

    public void setOccupiedCompartments(long occupiedCompartments) {
        this.occupiedCompartments = occupiedCompartments;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public boolean isMqttOnline() {
        return mqttOnline;
    }

    public void setMqttOnline(boolean mqttOnline) {
        this.mqttOnline = mqttOnline;
    }

    public LocalDateTime getLastSeenAt() {
        return lastSeenAt;
    }

    public void setLastSeenAt(LocalDateTime lastSeenAt) {
        this.lastSeenAt = lastSeenAt;
    }

    public String getFirmwareVersion() {
        return firmwareVersion;
    }

    public void setFirmwareVersion(String firmwareVersion) {
        this.firmwareVersion = firmwareVersion;
    }

    public boolean isHasDeviceSecret() {
        return hasDeviceSecret;
    }

    public void setHasDeviceSecret(boolean hasDeviceSecret) {
        this.hasDeviceSecret = hasDeviceSecret;
    }
}
