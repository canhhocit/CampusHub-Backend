package com.campushub.modules.order.message.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record OrderMessageResponse(Long id, String body, UUID clientMessageId, boolean sentByMe,
                                   LocalDateTime createdAt, LocalDateTime readAt) {
}
