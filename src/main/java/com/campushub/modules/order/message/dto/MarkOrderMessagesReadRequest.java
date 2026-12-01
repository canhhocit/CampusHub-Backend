package com.campushub.modules.order.message.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record MarkOrderMessagesReadRequest(@NotNull @Positive Long throughMessageId) {
}
