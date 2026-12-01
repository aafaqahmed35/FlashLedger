package com.flashledger.web.dto;

import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ReservationHoldResponse(
        UUID id,
        UUID itemId,
        String itemSku,
        String userId,
        int quantity,
        ReservationStatus status,
        OffsetDateTime expiresAt,
        OffsetDateTime createdAt
) {
    public static ReservationHoldResponse from(ReservationHold hold) {
        return new ReservationHoldResponse(
                hold.getId(),
                hold.getItem().getId(),
                hold.getItem().getSku(),
                hold.getUserId(),
                hold.getQuantity(),
                hold.getStatus(),
                hold.getExpiresAt(),
                hold.getCreatedAt()
        );
    }
}
