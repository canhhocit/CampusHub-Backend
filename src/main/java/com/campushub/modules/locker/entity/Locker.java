package com.campushub.modules.locker.entity;

import com.campushub.common.model.BaseEntity;
import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "lockers")
public class Locker extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "location", nullable = false, length = 255)
    private String location;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LockerStatus status = LockerStatus.ACTIVE;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "device_secret_encrypted", length = 512)
    private String deviceSecretEncrypted;

    @Column(name = "mqtt_online", nullable = false)
    private boolean mqttOnline = false;

    @Column(name = "last_seen_at")
    private java.time.LocalDateTime lastSeenAt;

    @Column(name = "firmware_version", length = 50)
    private String firmwareVersion;

    @OneToMany(mappedBy = "locker", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<Compartment> compartments = new ArrayList<>();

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

    public List<Compartment> getCompartments() {
        return compartments;
    }

    public void setCompartments(List<Compartment> compartments) {
        this.compartments = compartments;
    }

    public String getDeviceSecretEncrypted() {
        return deviceSecretEncrypted;
    }

    public void setDeviceSecretEncrypted(String deviceSecretEncrypted) {
        this.deviceSecretEncrypted = deviceSecretEncrypted;
    }

    public boolean isMqttOnline() {
        return mqttOnline;
    }

    public void setMqttOnline(boolean mqttOnline) {
        this.mqttOnline = mqttOnline;
    }

    public java.time.LocalDateTime getLastSeenAt() {
        return lastSeenAt;
    }

    public void setLastSeenAt(java.time.LocalDateTime lastSeenAt) {
        this.lastSeenAt = lastSeenAt;
    }

    public String getFirmwareVersion() {
        return firmwareVersion;
    }

    public void setFirmwareVersion(String firmwareVersion) {
        this.firmwareVersion = firmwareVersion;
    }
}
