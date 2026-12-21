package com.ev.charging.services.settlement.repository;

import com.ev.charging.services.settlement.model.SettledSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface SettledSessionRepository extends JpaRepository<SettledSession, Long> {

    @Query("""
            SELECT s FROM SettledSession s
            WHERE s.settledAt >= :periodStart
              AND s.settledAt <= :periodEnd
              AND (:operatorId IS NULL OR s.operatorId = :operatorId)
              AND NOT EXISTS (
                  SELECT 1 FROM PayoutItem pi
                  WHERE pi.operatorId = s.operatorId AND pi.sessionId = s.sessionId
              )
            ORDER BY s.operatorId ASC, s.sessionId ASC
            """)
    List<SettledSession> findUnpaidInPeriod(Instant periodStart, Instant periodEnd, Long operatorId);
}
