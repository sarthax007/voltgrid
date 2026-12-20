package com.ev.charging.services.repository;

import com.ev.charging.services.model.ReservationTransition;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReservationTransitionRepository extends JpaRepository<ReservationTransition, Long> {

    List<ReservationTransition> findByReservationIdOrderByTransitionedAtAscIdAsc(Long reservationId);
}
