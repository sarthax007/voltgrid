package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.Session;
import com.ev.charging.services.session.model.Session.SessionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface SessionRepository extends JpaRepository<Session, Long> {

    List<Session> findByReservationId(Long reservationId);

    List<Session> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<Session> findByIdempotencyKey(String idempotencyKey);

    List<Session> findByStatusAndStartedAtBefore(SessionStatus status, Instant cutoff);

    Optional<Session> findFirstByChargerIdAndStatusOrderByIdDesc(Long chargerId, SessionStatus status);
}
