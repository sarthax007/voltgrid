package com.ev.charging.services.repository;

import com.ev.charging.services.model.Reservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    List<Reservation> findByUserId(String userId);

    List<Reservation> findByUserIdOrderByCreatedAtDesc(String userId);

    List<Reservation> findByChargerIdOrderByStartTimeAsc(Long chargerId);
}
