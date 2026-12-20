package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.Session;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SessionRepository extends JpaRepository<Session, Long> {

    List<Session> findByReservationId(Long reservationId);
}
