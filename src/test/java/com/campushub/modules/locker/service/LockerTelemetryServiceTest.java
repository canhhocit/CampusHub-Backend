package com.campushub.modules.locker.service;

import com.campushub.infrastructure.mqtt.LockerMqttGateway;
import com.campushub.infrastructure.mqtt.MqttProperties;
import com.campushub.modules.audit.service.AuditService;
import com.campushub.modules.locker.dto.KioskSessionConfirmRequest;
import com.campushub.modules.locker.dto.LockerEventSyncRequest;
import com.campushub.modules.locker.entity.*;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerIncidentRepository;
import com.campushub.modules.locker.repository.LockerOfflineEventRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.order.entity.Order;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LockerTelemetryServiceTest {

    @Mock
    private LockerRepository lockerRepository;
    @Mock
    private CompartmentRepository compartmentRepository;
    @Mock
    private LockerIncidentRepository lockerIncidentRepository;
    @Mock
    private LockerOfflineEventRepository lockerOfflineEventRepository;
    @Mock
    private AuditService auditService;

    private LockerTelemetryService telemetryService;

    @BeforeEach
    void setUp() {
        telemetryService = new LockerTelemetryService(
                lockerRepository,
                compartmentRepository,
                lockerIncidentRepository,
                lockerOfflineEventRepository,
                auditService,
                new ObjectMapper()
        );
    }

    @Test
    void duplicateEventIdIsIgnoredWithoutCreatingDuplicateIncident() {
        Locker locker = new Locker();
        locker.setCode("L01");

        Compartment comp = new Compartment();
        comp.setCode("A1");
        comp.setLocker(locker);

        LockerEventSyncRequest req = new LockerEventSyncRequest();
        req.setEventId("evt-tamper-001");
        req.setEventType("TAMPER_DOOR_OPEN");
        req.setCompartmentCode("A1");
        req.setWeightKg(0.45);
        req.setOccurredAt(1734150000L);

        when(lockerRepository.findById(1L)).thenReturn(Optional.of(locker));
        when(compartmentRepository.findByLockerIdAndCode(1L, "A1")).thenReturn(Optional.of(comp));
        locker.setId(1L);
        LockerOfflineEvent existing = new LockerOfflineEvent();
        existing.setLocker(locker);
        when(lockerOfflineEventRepository.findByEventId("evt-tamper-001"))
                .thenReturn(Optional.empty()).thenReturn(Optional.of(existing));
        when(lockerOfflineEventRepository.save(any(LockerOfflineEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(lockerIncidentRepository.save(any(LockerIncident.class))).thenAnswer(inv -> inv.getArgument(0));

        String first = telemetryService.handleEvent(1L, req);
        String second = telemetryService.handleEvent(1L, req);

        assertEquals("PROCESSED", first);
        assertEquals("DUPLICATE_IGNORED", second);
        verify(lockerIncidentRepository, times(1)).save(any(LockerIncident.class));
    }

    @Test
    void offlineActionCreatesOneReviewForRepeatedReceipts() {
        Locker locker = new Locker();
        locker.setId(1L);
        LockerOfflineEvent existing = new LockerOfflineEvent();
        existing.setLocker(locker);
        when(lockerRepository.findById(1L)).thenReturn(Optional.of(locker));
        when(lockerOfflineEventRepository.findByEventId("evt-1"))
                .thenReturn(Optional.empty()).thenReturn(Optional.of(existing));
        LockerEventSyncRequest req = new LockerEventSyncRequest();
        req.setEventId(" evt-1 ");
        req.setEventType("OFFLINE_ACTION_SYNC");
        req.setActionType("RETURN_DEPOSIT");
        assertEquals("PROCESSED", telemetryService.handleEvent(1L, req));
        assertEquals("DUPLICATE_IGNORED", telemetryService.handleEvent(1L, req));
        assertEquals("INVALID", telemetryService.handleEvent(2L, req));
        verify(lockerIncidentRepository).save(argThat(review ->
                review.getStatus() == LockerIncidentStatus.OPEN && review.getLocker() == locker
                && review.getNote().contains("RETURN_DEPOSIT") && review.getNote().endsWith("eventId=evt-1")));
        verifyNoMoreInteractions(lockerIncidentRepository);
    }

    @Test
    void evaluateWeightAnomalyFlagsOrderAndCreatesSecurityIncident() {
        Locker locker = new Locker();
        locker.setCode("L01");
        Compartment comp = new Compartment();
        comp.setCode("A2");
        comp.setLocker(locker);

        Order order = new Order();
        order.setOrderNumber("ORD-123");
        order.setDepositWeightKg(1.00);

        when(lockerIncidentRepository.save(any(LockerIncident.class))).thenAnswer(inv -> inv.getArgument(0));

        boolean flagged = telemetryService.evaluateWeightAnomaly(order, locker, comp, 1.00, 0.60, "BUYER_PICKUP");
        assertTrue(flagged);
        assertTrue(order.isWeightAnomalyFlagged());
        assertNotNull(order.getWeightAnomalyReason());
        verify(lockerIncidentRepository, times(1)).save(argThat(inc ->
                inc.getType() == LockerIncidentType.SECURITY_CONCERN
                        && inc.getSeverity() == LockerIncidentSeverity.HIGH));
    }

    @Test
    void legacyNullWeightsDoNotTriggerAnomaly() {
        Order order = new Order();
        boolean flagged = telemetryService.evaluateWeightAnomaly(order, null, null, null, null, "BUYER_PICKUP");
        assertFalse(flagged);
        assertFalse(order.isWeightAnomalyFlagged());
        verifyNoInteractions(lockerIncidentRepository);

        KioskSessionConfirmRequest legacyReq = new KioskSessionConfirmRequest(true);
        assertNull(legacyReq.getWeightKg());
        assertNull(legacyReq.getInitialWeightKg());
    }

    @Test
    void handleStatusMessageUpdatesOnlineAndLastSeen() {
        Locker locker = new Locker();
        locker.setCode("L01");
        when(lockerRepository.findById(1L)).thenReturn(Optional.of(locker));
        when(lockerRepository.save(any(Locker.class))).thenAnswer(inv -> inv.getArgument(0));

        telemetryService.handleStatusMessage(1L, "{\"online\":true,\"fw\":\"4.0.0\"}");
        assertTrue(locker.isMqttOnline());
        assertEquals("4.0.0", locker.getFirmwareVersion());
        assertNotNull(locker.getLastSeenAt());

        telemetryService.handleStatusMessage(1L, "{\"online\":false}");
        assertFalse(locker.isMqttOnline());
    }

    @Test
    void mqttGatewayWithUnreachableBrokerStartsNonBlocking() {
        MqttProperties props = new MqttProperties();
        props.setEnabled(true);
        props.setBrokerUrl("tcp://127.0.0.1:59999");
        props.setClientId("test-unreachable");

        LockerMqttGateway gateway = new LockerMqttGateway(props, telemetryService);
        try {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(3), gateway::start);
            assertFalse(gateway.isConnected());
        } finally {
            gateway.stop();
        }
    }
}
