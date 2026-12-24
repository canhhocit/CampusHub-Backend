package com.campushub.infrastructure.mqtt;

import com.campushub.modules.locker.dto.LockerEventSyncRequest;
import com.campushub.modules.locker.service.LockerTelemetryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

@Service
public class LockerMqttGateway implements MqttCallbackExtended {

    private static final Logger log = LoggerFactory.getLogger(LockerMqttGateway.class);

    private final MqttProperties properties;
    private final LockerTelemetryService telemetryService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private MqttAsyncClient client;

    public LockerMqttGateway(MqttProperties properties, LockerTelemetryService telemetryService) {
        this.properties = properties;
        this.telemetryService = telemetryService;
    }

    @PostConstruct
    public void start() {
        if (!properties.isEnabled()) {
            log.info("MQTT Gateway is disabled (app.mqtt.enabled=false)");
            return;
        }
        try {
            client = new MqttAsyncClient(properties.getBrokerUrl(), properties.getClientId(), new MemoryPersistence());
            client.setCallback(this);

            MqttConnectOptions options = new MqttConnectOptions();
            options.setAutomaticReconnect(true);
            options.setCleanSession(true);
            options.setConnectionTimeout(5);
            if (properties.getUsername() != null && !properties.getUsername().isBlank()) {
                options.setUserName(properties.getUsername());
            }
            if (properties.getPassword() != null && !properties.getPassword().isEmpty()) {
                options.setPassword(properties.getPassword().toCharArray());
            }

            // connectComplete subscribes on both the first connection and subsequent reconnects.
            client.connect(options, null, new IMqttActionListener() {
                public void onSuccess(IMqttToken token) {
                    log.info("MQTT Gateway connected to {}", properties.getBrokerUrl());
                }

                public void onFailure(IMqttToken token, Throwable ex) {
                    log.warn("MQTT unavailable at startup. HTTP fallback remains active", ex);
                }
            });
        } catch (Exception ex) {
            log.warn("MQTT broker {} unreachable on startup (HTTP fallback remains active): {}",
                    properties.getBrokerUrl(), ex.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnect().waitForCompletion(3000);
                }
                client.close(true);
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isConnected() {
        return client != null && client.isConnected();
    }

    public boolean publishCommand(Long lockerId, String payloadJson) {
        if (!isConnected() || lockerId == null || payloadJson == null) {
            return false;
        }
        try {
            String topic = properties.getTopicPrefix() + "/" + lockerId + "/cmd";
            MqttMessage msg = new MqttMessage(payloadJson.getBytes(StandardCharsets.UTF_8));
            msg.setQos(1);
            msg.setRetained(false);
            client.publish(topic, msg).waitForCompletion(5000);
            return true;
        } catch (Exception ex) {
            log.warn("Failed to publish MQTT command for locker {}: {}", lockerId, ex.getMessage());
            return false;
        }
    }

    private void subscribeTopics() throws MqttException {
        if (client != null && client.isConnected()) {
            String prefix = properties.getTopicPrefix();
            client.subscribe(prefix + "/+/status", 1);
            client.subscribe(prefix + "/+/events", 1);
        }
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        try {
            subscribeTopics();
            log.info("MQTT Gateway subscribed to {}/+/status and events (reconnect={})",
                    properties.getTopicPrefix(), reconnect);
        } catch (Exception ex) {
            log.warn("MQTT subscribe after reconnect failed: {}", ex.getMessage());
        }
    }

    @Override
    public void connectionLost(Throwable cause) {
        log.warn("MQTT connection lost: {}", cause != null ? cause.getMessage() : "unknown");
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        try {
            String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
            Long lockerId = extractLockerId(topic);
            if (lockerId == null) {
                return;
            }
            if (topic.endsWith("/status")) {
                telemetryService.handleStatusMessage(lockerId, payload);
            } else if (topic.endsWith("/events")) {
                LockerEventSyncRequest req = objectMapper.readValue(payload, LockerEventSyncRequest.class);
                telemetryService.handleEvent(lockerId, req);
            }
        } catch (Exception ex) {
            log.warn("Error processing MQTT message on topic {}: {}", topic, ex.getMessage());
        }
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
    }

    private Long extractLockerId(String topic) {
        String prefix = properties.getTopicPrefix() + "/";
        if (!topic.startsWith(prefix)) {
            return null;
        }
        String rest = topic.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        try {
            return Long.parseLong(rest.substring(0, slash));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
