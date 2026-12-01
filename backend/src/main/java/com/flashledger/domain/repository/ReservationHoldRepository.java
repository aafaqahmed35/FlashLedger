package com.flashledger.domain.repository;

import com.flashledger.domain.model.ReservationHold;
import com.flashledger.domain.model.ReservationStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationHoldRepository extends JpaRepository<ReservationHold, UUID> {

    @EntityGraph(attributePaths = "item")
    Optional<ReservationHold> findWithItemById(UUID id);

    @EntityGraph(attributePaths = "item")
    List<ReservationHold> findTop100ByOrderByCreatedAtDesc();

    @EntityGraph(attributePaths = "item")
    List<ReservationHold> findTop100ByStatusOrderByCreatedAtDesc(ReservationStatus status);

    List<ReservationHold> findByUserIdOrderByCreatedAtDesc(String userId);

    List<ReservationHold> findByStatusAndExpiresAtBefore(ReservationStatus status, OffsetDateTime cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE reservation_holds SET status = 'RELEASED' WHERE id = :holdId AND status = 'ACTIVE'",
            nativeQuery = true
    )
    int markReleasedIfActive(@Param("holdId") UUID holdId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE reservation_holds SET status = 'CONFIRMED' "
                    + "WHERE id = :holdId AND status = 'ACTIVE' AND expires_at > :now",
            nativeQuery = true
    )
    int markConfirmedIfActiveAndUnexpired(@Param("holdId") UUID holdId, @Param("now") OffsetDateTime now);

    @Query(
            value = "SELECT * FROM reservation_holds WHERE status = 'ACTIVE' AND expires_at <= :now "
                    + "ORDER BY expires_at ASC LIMIT :batchSize FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<ReservationHold> claimExpiredActiveHolds(
            @Param("now") OffsetDateTime now,
            @Param("batchSize") int batchSize
    );
}
