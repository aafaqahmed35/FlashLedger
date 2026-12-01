package com.flashledger.service;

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
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final Clock clock;

    public InventoryService(InventoryRepository inventoryRepository,
                            ReservationHoldRepository reservationHoldRepository) {
        this(inventoryRepository, reservationHoldRepository, Clock.systemUTC());
    }

    @Autowired
    public InventoryService(InventoryRepository inventoryRepository,
                            ReservationHoldRepository reservationHoldRepository,
                            Clock clock) {
        this.inventoryRepository = inventoryRepository;
        this.reservationHoldRepository = reservationHoldRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<InventoryItem> listItems() {
        return inventoryRepository.findAllByOrderBySkuAsc();
    }

    @Transactional(readOnly = true)
    public List<ReservationHold> listHolds(ReservationStatus status) {
        if (status != null) {
            return reservationHoldRepository.findTop100ByStatusOrderByCreatedAtDesc(status);
        }
        return reservationHoldRepository.findTop100ByOrderByCreatedAtDesc();
    }

    @Transactional
    public ReservationHold createHold(UUID itemId, String userId, int quantity, int ttlSeconds) {
        InventoryItem item = inventoryRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory item not found: " + itemId));

        int updatedRows = inventoryRepository.decrementAvailableStock(itemId, quantity);
        if (updatedRows == 0) {
            throw new InsufficientStockException(
                    "Insufficient available stock for item " + item.getSku() + " (requested " + quantity + ")"
            );
        }

        OffsetDateTime expiresAt = OffsetDateTime.ofInstant(
                Instant.now(clock).plusSeconds(ttlSeconds),
                ZoneOffset.UTC
        );
        ReservationHold hold = new ReservationHold(
                null,
                item,
                userId,
                quantity,
                ReservationStatus.ACTIVE,
                expiresAt
        );
        return reservationHoldRepository.save(hold);
    }

    @Transactional
    public ReservationHold releaseHold(UUID holdId) {
        ReservationHold hold = reservationHoldRepository.findWithItemById(holdId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation hold not found: " + holdId));

        UUID itemId = hold.getItem().getId();
        int quantity = hold.getQuantity();

        int updatedRows = reservationHoldRepository.markReleasedIfActive(holdId);
        if (updatedRows == 0) {
            throw new IllegalStateException("Reservation hold " + holdId + " is not active and cannot be released");
        }

        int restoredRows = inventoryRepository.restoreAvailableStock(itemId, quantity);
        if (restoredRows == 0) {
            throw new IllegalStateException("Failed to restore stock for item " + itemId);
        }

        hold.setStatus(ReservationStatus.RELEASED);
        return hold;
    }
}
