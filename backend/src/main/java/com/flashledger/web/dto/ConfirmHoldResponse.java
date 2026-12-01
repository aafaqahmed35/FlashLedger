package com.flashledger.web.dto;

import com.flashledger.service.CheckoutService;

public record ConfirmHoldResponse(
        ReservationHoldResponse hold,
        JournalEntryResponse journalEntry,
        long totalCents
) {
    public static ConfirmHoldResponse from(CheckoutService.CheckoutConfirmation confirmation) {
        return new ConfirmHoldResponse(
                ReservationHoldResponse.from(confirmation.hold()),
                JournalEntryResponse.from(confirmation.journalEntry(), confirmation.journalEntry().getPostings()),
                confirmation.totalCents()
        );
    }
}
