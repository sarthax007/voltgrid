package com.ev.charging.services.repository;

import com.ev.charging.services.model.Charger;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChargerRepository extends JpaRepository<Charger, Long> {

    List<Charger> findByStationId(Long stationId);

    List<Charger> findByStationIdIn(List<Long> stationIds);

    Optional<Charger> findByExternalRef(String externalRef);
}
