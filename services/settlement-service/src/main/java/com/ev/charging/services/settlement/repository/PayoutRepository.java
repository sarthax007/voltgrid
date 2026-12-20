package com.ev.charging.services.settlement.repository;

import com.ev.charging.services.settlement.model.Payout;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PayoutRepository extends JpaRepository<Payout, Long> {

    Optional<Payout> findByIdempotencyKey(String idempotencyKey);

    List<Payout> findByOperatorId(Long operatorId);
}
