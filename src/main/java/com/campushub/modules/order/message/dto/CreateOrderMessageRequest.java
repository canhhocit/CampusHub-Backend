package com.campushub.modules.order.message.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateOrderMessageRequest(@NotNull String body, @NotNull UUID clientMessageId) {
}
