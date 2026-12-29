package com.campushub.modules.locker.service;

import com.campushub.modules.audit.entity.AuditAction;
import com.campushub.modules.audit.entity.AuditEntityType;
import com.campushub.modules.audit.service.AuditService;
import com.campushub.modules.locker.dto.LockerEventSyncRequest;
import com.campushub.modules.locker.entity.*;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerIncidentRepository;
import com.campushub.modules.locker.repository.LockerOfflineEventRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.order.entity.Order;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

@Service
public class LockerTelemetryService {

    private static final Logger log = LoggerFactory.getLogger(LockerTelemetryService.class);

    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final LockerIncidentRepository lockerIncidentRepository;
    private final LockerOfflineEventRepository lockerOfflineEventRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public LockerTelemetryService(LockerRepository lockerRepository,
                                  CompartmentRepository compartmentRepository,
                                  LockerIncidentRepository lockerIncidentRepository,
                                  LockerOfflineEventRepository lockerOfflineEventRepository,
                                  AuditService auditService,
                                  ObjectMapper objectMapper) {
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.lockerIncidentRepository = lockerIncidentRepository;
        this.lockerOfflineEventRepository = lockerOfflineEventRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void handleStatusMessage(Long lockerId, String payloadJson) {
        if (lockerId == null || payloadJson == null || payloadJson.isBlank()) {
            return;
        }
        Locker locker = lockerRepository.findById(lockerId).orElse(null);
        if (locker == null) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            boolean online = root.path("online").asBoolean(false);
            locker.setMqttOnline(online);
            if (online) {
                locker.setLastSeenAt(LocalDateTime.now());
            }
            String fw = root.path("fw").asText(null);
            if (fw != null && !fw.isBlank()) {
                locker.setFirmwareVersion(fw);
            }
            lockerRepository.save(locker);
        } catch (Exception ex) {
            log.warn("Failed to parse MQTT status payload for locker {}: {}", lockerId, ex.getMessage());
        }
    }

    @Transactional
    public String handleEvent(Long lockerId, LockerEventSyncRequest req) {
        if (lockerId == null || req == null || req.getEventId() == null || req.getEventId().isBlank()) {
            return "INVALID";
        }
        String eventId = req.getEventId().trim();
        LockerOfflineEvent existing = lockerOfflineEventRepository.findByEventId(eventId).orElse(null);
        if (existing != null) {
            return lockerId.equals(existing.getLocker().getId()) ? "DUPLICATE_IGNORED" : "INVALID";
        }

        Locker locker = lockerRepository.findById(lockerId).orElse(null);
        if (locker == null) {
            return "INVALID";
        }

        Compartment compartment = null;
        if (req.getCompartmentCode() != null && !req.getCompartmentCode().isBlank()) {
            compartment = compartmentRepository
                    .findByLockerIdAndCode(lockerId, req.getCompartmentCode().trim().toUpperCase(Locale.ROOT))
                    .orElse(null);
        }

        String eventType = req.getEventType() != null ? req.getEventType().trim().toUpperCase(Locale.ROOT) : "UNKNOWN";
        LockerOfflineEvent entity = new LockerOfflineEvent();
        entity.setLocker(locker);
        entity.setEventId(eventId);
        entity.setEventType(eventType);
        entity.setCompartmentCode(req.getCompartmentCode());
        entity.setActionType(req.getActionType());
        entity.setWeightKg(req.getWeightKg());
        if (req.getOccurredAt() != null && req.getOccurredAt() > 0) {
            entity.setOccurredAt(LocalDateTime.ofInstant(Instant.ofEpochSecond(req.getOccurredAt()), ZoneOffset.UTC));
        }
        entity.setSyncedAt(LocalDateTime.now());
        entity.setProcessedStatus("PROCESSED");
        try {
            entity.setDetailJson(objectMapper.writeValueAsString(req));
        } catch (Exception ignored) {
            entity.setDetailJson(null);
        }
        lockerOfflineEventRepository.save(entity);

        if ("TAMPER_DOOR_OPEN".equals(eventType) || "TAMPER_WEIGHT_DROP".equals(eventType) || "DOOR_AJAR".equals(eventType)) {
            LockerIncident incident = new LockerIncident();
            incident.setLocker(locker);
            incident.setCompartment(compartment);
            incident.setType(LockerIncidentType.SECURITY_CONCERN);
            incident.setSeverity(LockerIncidentSeverity.HIGH);
            incident.setStatus(LockerIncidentStatus.OPEN);
            incident.setNote(String.format(
                    "[IoT Alert: %s] Ngăn %s (trọng lượng %.2f kg, eventId=%s)",
                    eventType,
                    req.getCompartmentCode() != null ? req.getCompartmentCode() : "?",
                    req.getWeightKg() != null ? req.getWeightKg() : 0.0,
                    req.getEventId()
            ));
            lockerIncidentRepository.save(incident);
            auditService.log(
                    AuditAction.LOCKER_STATUS_CHANGE,
                    AuditEntityType.LOCKER,
                    lockerId,
                    "Hardware tamper/security event: " + eventType + " at " + req.getCompartmentCode()
            );
        } else if ("OFFLINE_ACTION_SYNC".equals(eventType)) {
            // An offline OTP event has no verified order reference. Route it to
            // the existing operator workflow without changing payment or order state.
            LockerIncident review = new LockerIncident();
            review.setLocker(locker);
            review.setCompartment(compartment);
            review.setType(LockerIncidentType.OTHER);
            review.setSeverity(LockerIncidentSeverity.MEDIUM);
            review.setStatus(LockerIncidentStatus.OPEN);
            review.setNote("Cần đối soát giao nhận ngoại tuyến. Thao tác " + req.getActionType()
                    + ", ngăn " + req.getCompartmentCode() + ", eventId=" + eventId);
            lockerIncidentRepository.save(review);
            auditService.log(
                    AuditAction.LOCKER_STATUS_CHANGE,
                    AuditEntityType.LOCKER,
                    lockerId,
                    "Pending offline review " + eventId + " " + req.getActionType() + " at " + req.getCompartmentCode()
                            + " (weight=" + req.getWeightKg() + "kg)"
            );
        }

        return "PROCESSED";
    }

    public boolean evaluateWeightAnomaly(Order order, Locker locker, Compartment compartment,
                                         Double expectedKg, Double actualKg, String phase) {
        if (order == null || expectedKg == null || actualKg == null) {
            return false;
        }
        double diff = Math.abs(actualKg - expectedKg);
        double tolerance = Math.max(0.10, expectedKg * 0.15);
        if (diff <= tolerance) {
            return false;
        }

        String reason = String.format(
                "Lệch trọng lượng ở pha %s (Đơn %s): lúc gửi %.2f kg, đo thực tế %.2f kg (chênh %.2f kg > ngưỡng %.2f kg)",
                phase, order.getOrderNumber(), expectedKg, actualKg, diff, tolerance
        );
        order.setWeightAnomalyFlagged(true);
        order.setWeightAnomalyReason(reason);

        if (locker != null) {
            LockerIncident incident = new LockerIncident();
            incident.setLocker(locker);
            incident.setCompartment(compartment);
            incident.setType(LockerIncidentType.SECURITY_CONCERN);
            incident.setSeverity(LockerIncidentSeverity.HIGH);
            incident.setStatus(LockerIncidentStatus.OPEN);
            incident.setNote(reason);
            lockerIncidentRepository.save(incident);
        }
        return true;
    }
}
