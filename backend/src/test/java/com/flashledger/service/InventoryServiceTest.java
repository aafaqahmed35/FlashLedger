package com.flashledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flashledger.domain.model.InventoryItem;
import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import com.flashledger.domain.repository.InventoryRepository;
import com.flashledger.domain.repository.ReservationHoldRepository;
import com.flashledger.exception.InsufficientStockException;
import com.flashledger.exception.ResourceNotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T16:30:00Z");

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private ReservationHoldRepository reservationHoldRepository;

    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        inventoryService = new InventoryService(
                inventoryRepository,
                reservationHoldRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createHoldSucceedsWhenStockAvailable() {
        UUID itemId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(itemId, "FL-GPU-5090-FE", "Apex RTX-5090", 25, 25, 199900L);

        when(inventoryRepository.findById(itemId)).thenReturn(Optional.of(item));
        when(inventoryRepository.decrementAvailableStock(itemId, 2)).thenReturn(1);
        when(reservationHoldRepository.save(any(ReservationHold.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ReservationHold hold = inventoryService.createHold(itemId, "user-alice", 2, 300);

        assertThat(hold.getItem()).isSameAs(item);
        assertThat(hold.getUserId()).isEqualTo("user-alice");
        assertThat(hold.getQuantity()).isEqualTo(2);
        assertThat(hold.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(hold.getExpiresAt())
                .isEqualTo(OffsetDateTime.ofInstant(FIXED_NOW.plusSeconds(300), ZoneOffset.UTC));
        verify(reservationHoldRepository).save(any(ReservationHold.class));
    }

    @Test
    void createHoldThrowsNotFoundWhenItemMissing() {
        UUID itemId = UUID.randomUUID();
        when(inventoryRepository.findById(itemId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inventoryService.createHold(itemId, "user-alice", 1, 300))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(inventoryRepository, never()).decrementAvailableStock(any(), any(Integer.class));
        verify(reservationHoldRepository, never()).save(any());
    }

    @Test
    void createHoldThrowsInsufficientStockWhenConditionalDecrementAffectsZeroRows() {
        UUID itemId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(itemId, "FL-GPU-5090-FE", "Apex RTX-5090", 25, 1, 199900L);

        when(inventoryRepository.findById(itemId)).thenReturn(Optional.of(item));
        when(inventoryRepository.decrementAvailableStock(itemId, 5)).thenReturn(0);

        assertThatThrownBy(() -> inventoryService.createHold(itemId, "user-alice", 5, 300))
                .isInstanceOf(InsufficientStockException.class)
                .hasMessageContaining("FL-GPU-5090-FE");

        verify(reservationHoldRepository, never()).save(any());
    }

    @Test
    void releaseHoldRestoresStockOnceWhenTransitionSucceeds() {
        UUID itemId = UUID.randomUUID();
        UUID holdId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(itemId, "FL-KEY-MECH-01", "Carbon75", 50, 47, 24900L);
        ReservationHold hold = new ReservationHold(
                holdId,
                item,
                "user-bob",
                3,
                ReservationStatus.ACTIVE,
                OffsetDateTime.ofInstant(FIXED_NOW.plusSeconds(120), ZoneOffset.UTC)
        );

        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.of(hold));
        when(reservationHoldRepository.markReleasedIfActive(holdId)).thenReturn(1);
        when(inventoryRepository.restoreAvailableStock(itemId, 3)).thenReturn(1);

        ReservationHold released = inventoryService.releaseHold(holdId);

        assertThat(released.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        verify(inventoryRepository).restoreAvailableStock(itemId, 3);
    }

    @Test
    void releaseHoldRejectsDuplicateOrConcurrentReleaseWithoutRestoringStock() {
        UUID itemId = UUID.randomUUID();
        UUID holdId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(itemId, "FL-KEY-MECH-01", "Carbon75", 50, 50, 24900L);
        ReservationHold alreadyReleasedHold = new ReservationHold(
                holdId,
                item,
                "user-bob",
                3,
                ReservationStatus.RELEASED,
                OffsetDateTime.ofInstant(FIXED_NOW.plusSeconds(120), ZoneOffset.UTC)
        );

        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.of(alreadyReleasedHold));
        when(reservationHoldRepository.markReleasedIfActive(holdId)).thenReturn(0);

        assertThatThrownBy(() -> inventoryService.releaseHold(holdId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not active");

        verify(inventoryRepository, never()).restoreAvailableStock(any(), any(Integer.class));
    }

    @Test
    void releaseHoldThrowsNotFoundWhenHoldMissing() {
        UUID holdId = UUID.randomUUID();
        when(reservationHoldRepository.findWithItemById(holdId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inventoryService.releaseHold(holdId))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(reservationHoldRepository, never()).markReleasedIfActive(any());
        verify(inventoryRepository, never()).restoreAvailableStock(any(), any(Integer.class));
    }
}
