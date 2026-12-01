package com.campushub.modules.marketplace.dto;

import jakarta.validation.constraints.NotNull;

public record SavedSearchAlertsRequest(@NotNull Boolean alertsEnabled) {}
