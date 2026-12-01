package com.flashledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flashledger.domain.model.InventoryItem;
import com.flashledger.domain.model.JournalEntry;
import com.flashledger.domain.model.JournalEntryStatus;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CheckoutServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T17:00:00Z");

    @Mock
    private ReservationHoldRepository reservationHoldRepository;

    @Mock
    private LedgerService ledgerService;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CheckoutService checkoutService;

    @BeforeEach
    void setUp() {
        checkoutService = new CheckoutService(
                reservationHoldRepository,
                ledgerService,
                outboxEventRepository,
                objectMapper,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void confirmHoldSettlesLedgerAndEmitsOutboxEvent() throws Exception {
        UUID holdId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        UUID buyerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        InventoryItem item = new InventoryItem(itemId, "FL-KEY-MECH-01", "Carbon75", 50, 48, 24900L);
        ReservationHold hold = new ReservationHold(
                holdId,
                item,
                "user-alice",
                2,
                ReservationStatus.ACTIVE,
                OffsetDateTime.ofInstant(FIXED_NOW.plusSeconds(120), ZoneOffset.UTC)
        );

        JournalEntry settledEntry = new JournalEntry(
                UUID.randomUUID(),
                "HOLD-" + holdId,
                "Checkout settlement",
                JournalEntryStatus.POSTED
        );

        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.of(hold));
        when(reservationHoldRepository.markConfirmedIfActiveAndUnexpired(
                holdId,
                OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC)
        )).thenReturn(1);
        when(ledgerService.postBalancedEntry(
                eq("HOLD-" + holdId),
                any(String.class),
                eq(List.of(
                        new PostingCommand(buyerId, PostingDirection.DEBIT, 49800L),
                        new PostingCommand(merchantId, PostingDirection.CREDIT, 49800L)
                ))
        )).thenReturn(settledEntry);
        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CheckoutService.CheckoutConfirmation confirmation =
                checkoutService.confirmHold(holdId, buyerId, merchantId);

        assertThat(confirmation.hold().getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(confirmation.totalCents()).isEqualTo(49800L);
        assertThat(confirmation.journalEntry()).isSameAs(settledEntry);

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        OutboxEvent event = outboxCaptor.getValue();
        assertThat(event.getAggregateType()).isEqualTo("RESERVATION_HOLD");
        assertThat(event.getEventType()).isEqualTo("HOLD_CONFIRMED");
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);

        JsonNode payload = objectMapper.readTree(event.getPayload());
        assertThat(payload.get("totalCents").asLong()).isEqualTo(49800L);
        assertThat(payload.get("journalEntryId").asText()).isEqualTo(settledEntry.getId().toString());
    }

    @Test
    void confirmHoldRejectsExpiredOrAlreadySettledHold() {
        UUID holdId = UUID.randomUUID();
        UUID buyerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(UUID.randomUUID(), "FL-KEY-MECH-01", "Carbon75", 50, 48, 24900L);
        ReservationHold hold = new ReservationHold(
                holdId,
                item,
                "user-alice",
                2,
                ReservationStatus.EXPIRED,
                OffsetDateTime.ofInstant(FIXED_NOW.minusSeconds(10), ZoneOffset.UTC)
        );

        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.of(hold));
        when(reservationHoldRepository.markConfirmedIfActiveAndUnexpired(
                holdId,
                OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC)
        )).thenReturn(0);

        assertThatThrownBy(() -> checkoutService.confirmHold(holdId, buyerId, merchantId))
                .isInstanceOf(IllegalStateException.class);

        verify(ledgerService, never()).postBalancedEntry(any(), any(), any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void confirmHoldThrowsNotFoundWhenHoldMissing() {
        UUID holdId = UUID.randomUUID();
        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> checkoutService.confirmHold(holdId, UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(ledgerService, never()).postBalancedEntry(any(), any(), any());
    }
}
