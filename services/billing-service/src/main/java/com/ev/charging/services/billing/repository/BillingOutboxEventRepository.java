package com.ev.charging.services.billing.repository;

import com.ev.charging.services.billing.model.BillingOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BillingOutboxEventRepository extends JpaRepository<BillingOutboxEvent, Long> {

    List<BillingOutboxEvent> findByStatusOrderByCreatedAtAsc(String status);
}
