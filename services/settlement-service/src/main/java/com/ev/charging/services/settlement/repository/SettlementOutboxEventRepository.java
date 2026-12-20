package com.ev.charging.services.settlement.repository;

import com.ev.charging.services.settlement.model.SettlementOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SettlementOutboxEventRepository extends JpaRepository<SettlementOutboxEvent, Long> {

    List<SettlementOutboxEvent> findByStatusOrderByCreatedAtAsc(String status);
}
