package com.ev.charging.services.repository;

import com.ev.charging.services.model.ReservationOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReservationOutboxEventRepository extends JpaRepository<ReservationOutboxEvent, Long> {

    List<ReservationOutboxEvent> findByStatusOrderByCreatedAtAsc(String status);
}
