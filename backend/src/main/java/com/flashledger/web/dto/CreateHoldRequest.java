package com.flashledger.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateHoldRequest(
        @NotNull(message = "itemId is required")
        UUID itemId,

        @NotBlank(message = "userId is required")
        String userId,

        @NotNull(message = "quantity is required")
        @Min(value = 1, message = "quantity must be at least 1")
        Integer quantity,

        @Min(value = 5, message = "ttlSeconds must be at least 5")
        @Max(value = 3600, message = "ttlSeconds must be at most 3600")
        Integer ttlSeconds
) {
    private static final int DEFAULT_TTL_SECONDS = 300;

    public int resolvedTtlSeconds() {
        return ttlSeconds != null ? ttlSeconds : DEFAULT_TTL_SECONDS;
    }
}
