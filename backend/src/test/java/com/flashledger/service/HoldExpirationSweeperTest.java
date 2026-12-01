package com.flashledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flashledger.domain.model.InventoryItem;
import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import com.flashledger.domain.repository.InventoryRepository;
import com.flashledger.domain.repository.ReservationHoldRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HoldExpirationSweeperTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T16:40:00Z");

    @Mock
    private ReservationHoldRepository reservationHoldRepository;

    @Mock
    private InventoryRepository inventoryRepository;

    private HoldExpirationSweeper sweeper;

    @BeforeEach
    void setUp() {
        sweeper = new HoldExpirationSweeper(
                reservationHoldRepository,
                inventoryRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void sweepExpiredHoldsMarksExpiredAndAggregatesStockRestoration() {
        UUID itemId = UUID.randomUUID();
        InventoryItem item = new InventoryItem(itemId, "FL-DAC-TUBE-99", "Reference DAC", 15, 10, 89900L);
        OffsetDateTime past = OffsetDateTime.ofInstant(FIXED_NOW.minusSeconds(30), ZoneOffset.UTC);

        ReservationHold hold1 = new ReservationHold(UUID.randomUUID(), item, "user-alice", 2, ReservationStatus.ACTIVE, past);
        ReservationHold hold2 = new ReservationHold(UUID.randomUUID(), item, "user-bob", 3, ReservationStatus.ACTIVE, past);

        when(reservationHoldRepository.claimExpiredActiveHolds(
                OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC),
                HoldExpirationSweeper.BATCH_SIZE
        )).thenReturn(List.of(hold1, hold2));
        when(inventoryRepository.restoreAvailableStock(itemId, 5)).thenReturn(1);

        int expiredCount = sweeper.sweepExpiredHolds();

        assertThat(expiredCount).isEqualTo(2);
        assertThat(hold1.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(hold2.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        verify(reservationHoldRepository).saveAllAndFlush(List.of(hold1, hold2));
        verify(inventoryRepository).restoreAvailableStock(itemId, 5);
    }

    @Test
    void sweepExpiredHoldsDoesNothingWhenNoneFound() {
        when(reservationHoldRepository.claimExpiredActiveHolds(any(), eq(HoldExpirationSweeper.BATCH_SIZE)))
                .thenReturn(List.of());

        int expiredCount = sweeper.sweepExpiredHolds();

        assertThat(expiredCount).isZero();
        verify(reservationHoldRepository, never()).saveAllAndFlush(any());
        verify(inventoryRepository, never()).restoreAvailableStock(any(), any(Integer.class));
    }
}
