package com.ev.charging.services.repository;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    List<Reservation> findByUserId(String userId);

    List<Reservation> findByUserIdOrderByCreatedAtDesc(String userId);

    List<Reservation> findByChargerIdOrderByStartTimeAsc(Long chargerId);

    @Query("""
            SELECT r FROM Reservation r
            WHERE r.status = :pendingStatus
              AND ((r.expiresAt IS NOT NULL AND r.expiresAt <= :now)
                   OR (r.expiresAt IS NULL AND r.createdAt <= :fallbackCreatedCutoff))
            ORDER BY r.createdAt ASC
            """)
    List<Reservation> findExpiredPendingPayments(
            @Param("pendingStatus") ReservationStatus pendingStatus,
            @Param("now") Instant now,
            @Param("fallbackCreatedCutoff") Instant fallbackCreatedCutoff);

    List<Reservation> findByStatusAndStartTimeLessThanEqualOrderByStartTimeAsc(
            ReservationStatus status,
            LocalDateTime startTimeCutoff);
}
