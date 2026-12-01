package com.flashledger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flashledger.domain.model.JournalEntry;
import com.flashledger.domain.model.OutboxEvent;
import com.flashledger.domain.model.OutboxStatus;
import com.flashledger.domain.model.PostingDirection;
import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import com.flashledger.domain.repository.OutboxEventRepository;
import com.flashledger.domain.repository.ReservationHoldRepository;
import com.flashledger.exception.ResourceNotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutService {

    private final ReservationHoldRepository reservationHoldRepository;
    private final LedgerService ledgerService;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public CheckoutService(
            ReservationHoldRepository reservationHoldRepository,
            LedgerService ledgerService,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper) {
        this(reservationHoldRepository, ledgerService, outboxEventRepository, objectMapper, Clock.systemUTC());
    }

    @Autowired
    public CheckoutService(
            ReservationHoldRepository reservationHoldRepository,
            LedgerService ledgerService,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.reservationHoldRepository = reservationHoldRepository;
        this.ledgerService = ledgerService;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public CheckoutConfirmation confirmHold(UUID holdId, UUID buyerAccountId, UUID merchantAccountId) {
        ReservationHold hold = reservationHoldRepository.findWithItemById(holdId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation hold not found: " + holdId));

        int quantity = hold.getQuantity();
        UUID itemId = hold.getItem().getId();
        String sku = hold.getItem().getSku();
        long priceCents = hold.getItem().getPriceCents();
        String userId = hold.getUserId();

        OffsetDateTime now = OffsetDateTime.ofInstant(Instant.now(clock), ZoneOffset.UTC);
        int updated = reservationHoldRepository.markConfirmedIfActiveAndUnexpired(holdId, now);
        if (updated == 0) {
            throw new IllegalStateException(
                    "Reservation hold " + holdId + " cannot be confirmed (already confirmed, released, or expired)"
            );
        }

        long totalCents = Math.multiplyExact((long) quantity, priceCents);
        String referenceId = "HOLD-" + holdId;
        String description = "Checkout settlement for hold " + holdId + " (" + sku + " x" + quantity + ")";

        JournalEntry journalEntry = ledgerService.postBalancedEntry(
                referenceId,
                description,
                List.of(
                        new PostingCommand(buyerAccountId, PostingDirection.DEBIT, totalCents),
                        new PostingCommand(merchantAccountId, PostingDirection.CREDIT, totalCents)
                )
        );

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("holdId", holdId);
        payload.put("itemId", itemId);
        payload.put("sku", sku);
        payload.put("userId", userId);
        payload.put("quantity", quantity);
        payload.put("totalCents", totalCents);
        payload.put("buyerAccountId", buyerAccountId);
        payload.put("merchantAccountId", merchantAccountId);
        payload.put("journalEntryId", journalEntry.getId());
        payload.put("referenceId", referenceId);

        outboxEventRepository.save(new OutboxEvent(
                UUID.randomUUID(),
                "RESERVATION_HOLD",
                holdId.toString(),
                "HOLD_CONFIRMED",
                serializePayload(payload),
                OutboxStatus.PENDING
        ));

        hold.setStatus(ReservationStatus.CONFIRMED);
        return new CheckoutConfirmation(hold, journalEntry, totalCents);
    }

    private String serializePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize hold confirmation payload", ex);
        }
    }

    public record CheckoutConfirmation(
            ReservationHold hold,
            JournalEntry journalEntry,
            long totalCents
    ) {
    }
}
