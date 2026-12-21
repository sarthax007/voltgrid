package com.ev.charging.services.repository;

import com.ev.charging.services.model.StationOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StationOutboxEventRepository extends JpaRepository<StationOutboxEvent, Long> {

    List<StationOutboxEvent> findByStatusOrderByIdAsc(String status);
}
