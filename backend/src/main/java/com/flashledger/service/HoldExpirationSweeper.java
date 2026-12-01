package com.flashledger.service;

import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import com.flashledger.domain.repository.InventoryRepository;
import com.flashledger.domain.repository.ReservationHoldRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class HoldExpirationSweeper {

    private static final Logger log = LoggerFactory.getLogger(HoldExpirationSweeper.class);
    static final int BATCH_SIZE = 100;

    private final ReservationHoldRepository reservationHoldRepository;
    private final InventoryRepository inventoryRepository;
    private final Clock clock;

    public HoldExpirationSweeper(ReservationHoldRepository reservationHoldRepository,
                                 InventoryRepository inventoryRepository) {
        this(reservationHoldRepository, inventoryRepository, Clock.systemUTC());
    }

    @Autowired
    public HoldExpirationSweeper(ReservationHoldRepository reservationHoldRepository,
                                 InventoryRepository inventoryRepository,
                                 Clock clock) {
        this.reservationHoldRepository = reservationHoldRepository;
        this.inventoryRepository = inventoryRepository;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 5000)
    @Transactional
    public int sweepExpiredHolds() {
        List<ReservationHold> expiredHolds = reservationHoldRepository.claimExpiredActiveHolds(
                OffsetDateTime.now(clock),
                BATCH_SIZE
        );
        if (expiredHolds.isEmpty()) {
            return 0;
        }

        Map<UUID, Integer> quantitiesByItem = new TreeMap<>();
        for (ReservationHold hold : expiredHolds) {
            hold.setStatus(ReservationStatus.EXPIRED);
            quantitiesByItem.merge(hold.getItem().getId(), hold.getQuantity(), Integer::sum);
        }

        reservationHoldRepository.saveAllAndFlush(expiredHolds);

        for (Map.Entry<UUID, Integer> entry : quantitiesByItem.entrySet()) {
            int restored = inventoryRepository.restoreAvailableStock(entry.getKey(), entry.getValue());
            if (restored == 0) {
                throw new IllegalStateException("Failed to restore expired stock for item " + entry.getKey());
            }
        }

        log.info("Expired {} reservation holds across {} items", expiredHolds.size(), quantitiesByItem.size());
        return expiredHolds.size();
    }
}
