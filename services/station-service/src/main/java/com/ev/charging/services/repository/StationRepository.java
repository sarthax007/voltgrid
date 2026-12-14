package com.ev.charging.services.repository;

import com.ev.charging.services.model.Station;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Set;

@Repository
public interface StationRepository extends JpaRepository<Station, Long> {

    Station findByExternalId(String externalId);

    @Query("SELECT DISTINCT s FROM Station s " +
           "WHERE s.geohash LIKE :prefix " +
           "AND s.connectorType = :connector " +
           "AND s.powerKw >= :minPower " +
           "AND s.pricePerKwh <= :maxPrice " +
           "AND s.is_active = true")
    List<Station> searchByFilters(
            @Param("prefix") String geohashPrefix,
            @Param("connector") Station.ConnectorType connector,
            @Param("minPower") int minPower,
            @Param("maxPrice") double maxPrice);

    // Search within radius - approximate using geohash prefix
    @Query("SELECT s FROM Station s " +
           "WHERE s.geohash LIKE :prefix " +
           "AND s.is_active = true")
    List<Station> searchByGeohashPrefix(@Param("prefix") String prefix);
}