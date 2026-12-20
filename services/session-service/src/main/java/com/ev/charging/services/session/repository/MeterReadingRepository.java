package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.MeterReading;
import com.ev.charging.services.session.model.MeterReadingId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MeterReadingRepository extends JpaRepository<MeterReading, MeterReadingId> {

    List<MeterReading> findBySessionIdOrderByTsAsc(Long sessionId);
}
