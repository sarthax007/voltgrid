package com.ev.charging.services.repository;

import com.ev.charging.services.model.ReservationIdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ReservationIdempotencyRepository extends JpaRepository<ReservationIdempotencyRecord, Long> {

    Optional<ReservationIdempotencyRecord> findByIdempotencyKey(String idempotencyKey);
}
