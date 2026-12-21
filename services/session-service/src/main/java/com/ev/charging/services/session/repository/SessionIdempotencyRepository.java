package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.SessionIdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SessionIdempotencyRepository extends JpaRepository<SessionIdempotencyRecord, String> {
}
