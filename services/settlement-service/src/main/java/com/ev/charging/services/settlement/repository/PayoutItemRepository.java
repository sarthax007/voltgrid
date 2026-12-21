package com.ev.charging.services.settlement.repository;

import com.ev.charging.services.settlement.model.PayoutItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PayoutItemRepository extends JpaRepository<PayoutItem, Long> {

    List<PayoutItem> findByPayoutId(Long payoutId);

    boolean existsByOperatorIdAndSessionId(Long operatorId, Long sessionId);
}
