package com.ev.charging.services.settlement.repository;

import com.ev.charging.services.settlement.model.ReconciliationRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReconciliationRunRepository extends JpaRepository<ReconciliationRun, Long> {

    List<ReconciliationRun> findTop20ByOrderByRanAtDesc();
}
