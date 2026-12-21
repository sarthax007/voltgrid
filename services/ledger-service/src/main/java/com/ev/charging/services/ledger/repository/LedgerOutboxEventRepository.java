package com.ev.charging.services.ledger.repository;

import com.ev.charging.services.ledger.model.LedgerOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface LedgerOutboxEventRepository extends JpaRepository<LedgerOutboxEvent, Long> {

    List<LedgerOutboxEvent> findByStatusOrderByCreatedAtAsc(String status);
}
