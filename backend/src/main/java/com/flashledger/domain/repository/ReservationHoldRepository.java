package com.flashledger.domain.repository;

import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationHoldRepository extends JpaRepository<ReservationHold, UUID> {

    List<ReservationHold> findByUserIdOrderByCreatedAtDesc(String userId);

    List<ReservationHold> findByStatusAndExpiresAtBefore(ReservationStatus status, OffsetDateTime cutoff);
}
