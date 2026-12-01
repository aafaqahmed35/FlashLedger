package com.flashledger.service;

import com.flashledger.domain.model.PostingDirection;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record PostingCommand(
        @NotNull(message = "accountId is required")
        UUID accountId,

        @NotNull(message = "direction is required")
        PostingDirection direction,

        @Min(value = 1, message = "amountCents must be positive")
        long amountCents
) {
}
