package com.ev.charging.services.repository;

import com.ev.charging.services.model.PaymentIdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentIdempotencyRepository extends JpaRepository<PaymentIdempotencyRecord, Long> {

    Optional<PaymentIdempotencyRecord> findByIdempotencyKey(String idempotencyKey);
}
