package com.ev.charging.services.session.repository;

import com.ev.charging.services.session.model.MeterReading;
import com.ev.charging.services.session.model.MeterReadingId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface MeterReadingRepository extends JpaRepository<MeterReading, MeterReadingId> {

    List<MeterReading> findBySessionIdOrderByTsAsc(Long sessionId);

    @Query("SELECT m FROM MeterReading m WHERE m.sessionId = :sessionId ORDER BY m.ts ASC, m.seqNo ASC, m.id ASC")
    List<MeterReading> findOrderedReadings(Long sessionId);

    boolean existsBySessionIdAndSeqNo(Long sessionId, Long seqNo);

    boolean existsBySessionIdAndTs(Long sessionId, LocalDateTime ts);
}
