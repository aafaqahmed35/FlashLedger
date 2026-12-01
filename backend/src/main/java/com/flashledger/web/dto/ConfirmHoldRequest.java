package com.flashledger.web.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ConfirmHoldRequest(
        @NotNull(message = "buyerAccountId is required")
        UUID buyerAccountId,

        @NotNull(message = "merchantAccountId is required")
        UUID merchantAccountId
) {
}
