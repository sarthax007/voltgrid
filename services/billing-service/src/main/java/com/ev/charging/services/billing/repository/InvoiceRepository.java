package com.ev.charging.services.billing.repository;

import com.ev.charging.services.billing.model.Invoice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    Optional<Invoice> findBySessionId(Long sessionId);

    List<Invoice> findByUserIdOrderByCreatedAtDesc(String userId);
}
