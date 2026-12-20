package com.ev.charging.services.repository;

import com.ev.charging.services.model.Tariff;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TariffRepository extends JpaRepository<Tariff, Long> {

    List<Tariff> findByOperatorId(Long operatorId);

    List<Tariff> findByStationId(Long stationId);

    List<Tariff> findByChargerId(Long chargerId);

    List<Tariff> findByOperatorIdIn(List<Long> operatorIds);
}
