package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.SessionOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SessionOutboxEventRepository extends JpaRepository<SessionOutboxEvent, Long> {

    List<SessionOutboxEvent> findByStatusOrderByCreatedAtAsc(String status);
}
