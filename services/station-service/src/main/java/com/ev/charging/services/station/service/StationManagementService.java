package com.ev.charging.services.station.service;

import com.ev.charging.services.model.Charger;
import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.model.Tariff;
import com.ev.charging.services.repository.ChargerRepository;
import com.ev.charging.services.repository.OperatorRepository;
import com.ev.charging.services.repository.StationRepository;
import com.ev.charging.services.repository.TariffRepository;
import com.ev.charging.services.station.dto.ChargerDto;
import com.ev.charging.services.station.dto.ChargerRequest;
import com.ev.charging.services.station.dto.ConnectorSummaryDto;
import com.ev.charging.services.station.dto.OperatorDto;
import com.ev.charging.services.station.dto.OperatorRequest;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationRequest;
import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.services.station.dto.TariffRequest;
import com.ev.charging.services.station.geo.GeohashUtil;
import com.ev.charging.services.station.security.StationUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class StationManagementService {

    private static final int GEOHASH_PRECISION = 7;

    private final OperatorRepository operatorRepository;
    private final StationRepository stationRepository;
    private final ChargerRepository chargerRepository;
    private final TariffRepository tariffRepository;

    @Transactional
    public OperatorDto createOperator(OperatorRequest request, StationUserPrincipal principal) {
        if (operatorRepository.findByOperatorCode(request.operatorCode().trim()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "operatorCode already exists");
        }
        Operator operator = new Operator();
        operator.setOperatorCode(request.operatorCode().trim());
        operator.setOwnerUserId(principal.userId());
        operator.setName(request.name().trim());
        operator.setApiType(request.apiType());
        operator.setCommissionPct(request.commissionPct() != null
                ? request.commissionPct() : new BigDecimal("10.00"));
        operator.setStatus(request.status() != null
                ? request.status() : Operator.OperatorStatus.ACTIVE);
        return OperatorDto.from(operatorRepository.save(operator));
    }

    @Transactional(readOnly = true)
    public List<OperatorDto> listOperators() {
        return operatorRepository.findAll().stream()
                .map(OperatorDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public OperatorDto getOperator(Long operatorId) {
        return OperatorDto.from(findOperatorOrThrow(operatorId));
    }

    @Transactional
    public StationDetailDto createStation(StationRequest request, StationUserPrincipal principal) {
        Operator operator = findOperatorOrThrow(request.operatorId());
        verifyOperatorOwnership(operator, principal);
        if (stationRepository.findByExternalId(request.externalId().trim()) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Station externalId already exists");
        }
        Station station = new Station();
        applyStationFields(station, request, operator);
        Station saved = stationRepository.save(station);
        return buildStationDetail(saved, operator);
    }

    @Transactional
    public StationDetailDto updateStation(Long stationId, StationRequest request, StationUserPrincipal principal) {
        Station station = findStationOrThrow(stationId);
        Operator currentOwner = resolveStationOperator(station);
        verifyOperatorOwnership(currentOwner, principal);

        Operator targetOperator = findOperatorOrThrow(request.operatorId());
        verifyOperatorOwnership(targetOperator, principal);

        Station existingByExt = stationRepository.findByExternalId(request.externalId().trim());
        if (existingByExt != null && !existingByExt.getId().equals(stationId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Station externalId already exists");
        }
        applyStationFields(station, request, targetOperator);
        Station saved = stationRepository.save(station);
        return buildStationDetail(saved, targetOperator);
    }

    @Transactional
    public void deleteStation(Long stationId, StationUserPrincipal principal) {
        Station station = findStationOrThrow(stationId);
        Operator operator = resolveStationOperator(station);
        verifyOperatorOwnership(operator, principal);
        stationRepository.delete(station);
    }

    @Transactional(readOnly = true)
    public StationDetailDto getStationDetail(Long stationId) {
        Station station = findStationOrThrow(stationId);
        Operator operator = resolveStationOperatorOrNull(station);
        return buildStationDetail(station, operator);
    }

    @Transactional
    public ChargerDto addCharger(Long stationId, ChargerRequest request, StationUserPrincipal principal) {
        Station station = findStationOrThrow(stationId);
        verifyOperatorOwnership(resolveStationOperator(station), principal);
        if (chargerRepository.findByExternalRef(request.externalRef().trim()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Charger externalRef already exists");
        }
        Charger charger = new Charger();
        charger.setStationId(stationId);
        charger.setExternalRef(request.externalRef().trim());
        charger.setConnectorType(request.connectorType());
        charger.setPowerKw(request.powerKw());
        charger.setStatus(request.status() != null ? request.status() : Charger.ChargerStatus.AVAILABLE);
        return ChargerDto.from(chargerRepository.save(charger));
    }

    @Transactional
    public ChargerDto updateCharger(
            Long stationId,
            Long chargerId,
            ChargerRequest request,
            StationUserPrincipal principal) {
        Station station = findStationOrThrow(stationId);
        verifyOperatorOwnership(resolveStationOperator(station), principal);
        Charger charger = findChargerOnStationOrThrow(stationId, chargerId);
        chargerRepository.findByExternalRef(request.externalRef().trim())
                .filter(found -> !found.getId().equals(chargerId))
                .ifPresent(found -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Charger externalRef already exists");
                });
        charger.setExternalRef(request.externalRef().trim());
        charger.setConnectorType(request.connectorType());
        charger.setPowerKw(request.powerKw());
        if (request.status() != null) {
            charger.setStatus(request.status());
        }
        return ChargerDto.from(chargerRepository.save(charger));
    }

    @Transactional
    public void deleteCharger(Long stationId, Long chargerId, StationUserPrincipal principal) {
        Station station = findStationOrThrow(stationId);
        verifyOperatorOwnership(resolveStationOperator(station), principal);
        Charger charger = findChargerOnStationOrThrow(stationId, chargerId);
        chargerRepository.delete(charger);
    }

    @Transactional
    public TariffDto createTariff(TariffRequest request, StationUserPrincipal principal) {
        Operator operator = findOperatorOrThrow(request.operatorId());
        verifyOperatorOwnership(operator, principal);
        validateTariffReferences(operator.getId(), request);
        Tariff tariff = new Tariff();
        tariff.setOperatorId(operator.getId());
        tariff.setStationId(request.stationId());
        tariff.setChargerId(request.chargerId());
        tariff.setBasePricePerKwh(request.basePricePerKwh());
        tariff.setIdleFeePerMin(request.idleFeePerMin() != null ? request.idleFeePerMin() : BigDecimal.ZERO);
        tariff.setValidFrom(request.validFrom());
        tariff.setValidTo(request.validTo());
        return TariffDto.from(tariffRepository.save(tariff));
    }

    @Transactional
    public TariffDto updateTariff(Long tariffId, TariffRequest request, StationUserPrincipal principal) {
        Tariff tariff = tariffRepository.findById(tariffId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tariff not found"));
        Operator currentOwner = findOperatorOrThrow(tariff.getOperatorId());
        verifyOperatorOwnership(currentOwner, principal);
        Operator targetOperator = findOperatorOrThrow(request.operatorId());
        verifyOperatorOwnership(targetOperator, principal);
        validateTariffReferences(targetOperator.getId(), request);

        tariff.setOperatorId(targetOperator.getId());
        tariff.setStationId(request.stationId());
        tariff.setChargerId(request.chargerId());
        tariff.setBasePricePerKwh(request.basePricePerKwh());
        tariff.setIdleFeePerMin(request.idleFeePerMin() != null ? request.idleFeePerMin() : BigDecimal.ZERO);
        tariff.setValidFrom(request.validFrom());
        tariff.setValidTo(request.validTo());
        return TariffDto.from(tariffRepository.save(tariff));
    }

    @Transactional
    public void deleteTariff(Long tariffId, StationUserPrincipal principal) {
        Tariff tariff = tariffRepository.findById(tariffId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tariff not found"));
        verifyOperatorOwnership(findOperatorOrThrow(tariff.getOperatorId()), principal);
        tariffRepository.delete(tariff);
    }

    public List<ConnectorSummaryDto> summarizeConnectors(Station station, List<Charger> chargers) {
        if (chargers.isEmpty()) {
            return List.of(new ConnectorSummaryDto(station.getConnectorType().name(), station.getPowerKw(), 0));
        }
        Map<String, int[]> grouped = new LinkedHashMap<>();
        for (Charger charger : chargers) {
            String key = charger.getConnectorType().name();
            int[] stats = grouped.computeIfAbsent(key, k -> new int[] {0, 0});
            stats[0] = Math.max(stats[0], charger.getPowerKw());
            stats[1] += 1;
        }
        return grouped.entrySet().stream()
                .map(e -> new ConnectorSummaryDto(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .toList();
    }

    public TariffDto resolveActiveTariff(Station station, List<Tariff> operatorTariffs, Instant now) {
        return operatorTariffs.stream()
                .filter(t -> isActiveAt(t, now))
                .filter(t -> (t.getStationId() != null && t.getStationId().equals(station.getId()))
                        || (t.getStationId() == null && t.getChargerId() == null))
                .sorted(Comparator
                        .comparing((Tariff t) -> t.getStationId() != null ? 0 : 1)
                        .thenComparing(Tariff::getValidFrom, Comparator.reverseOrder())
                        .thenComparing(Tariff::getId, Comparator.reverseOrder()))
                .findFirst()
                .map(TariffDto::from)
                .orElse(null);
    }

    private StationDetailDto buildStationDetail(Station station, Operator operator) {
        List<Charger> chargers = chargerRepository.findByStationId(station.getId());
        List<ChargerDto> chargerDtos = chargers.stream().map(ChargerDto::from).toList();
        List<ConnectorSummaryDto> connectors = summarizeConnectors(station, chargers);
        List<Tariff> tariffs = operator != null
                ? tariffRepository.findByOperatorId(operator.getId())
                : tariffRepository.findByStationId(station.getId());
        TariffDto activeTariff = resolveActiveTariff(station, tariffs, Instant.now());

        return new StationDetailDto(
                station.getId(),
                station.getExternalId(),
                station.getName(),
                station.getAddress(),
                station.getGeohash(),
                station.getLatitude(),
                station.getLongitude(),
                station.getOperatorId(),
                station.getOperatorPk(),
                operator != null ? operator.getName() : station.getOperatorId(),
                station.isActive(),
                station.getStatus(),
                station.getPricePerKwh(),
                chargerDtos,
                connectors,
                activeTariff,
                station.getCreatedAt());
    }

    private void applyStationFields(Station station, StationRequest req, Operator operator) {
        station.setExternalId(req.externalId().trim());
        station.setName(req.name().trim());
        station.setAddress(req.address());
        station.setLatitude(req.latitude());
        station.setLongitude(req.longitude());
        station.setGeohash(GeohashUtil.encode(req.latitude(), req.longitude(), GEOHASH_PRECISION));
        station.setConnectorType(req.connectorType());
        station.setPowerKw(req.powerKw());
        station.setPricePerKwh(req.pricePerKwh());
        station.setOperatorId(operator.getOperatorCode());
        station.setOperatorPk(operator.getId());
        station.setActive(req.active() == null || req.active());
        station.setStatus(req.status() != null ? req.status() : Station.ConnectorStatus.AVAILABLE);
    }

    private void validateTariffReferences(Long operatorId, TariffRequest req) {
        if (req.validTo() != null && !req.validTo().isAfter(req.validFrom())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "validTo must be after validFrom");
        }
        if (req.stationId() != null) {
            Station station = findStationOrThrow(req.stationId());
            if (!operatorId.equals(station.getOperatorPk())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Station does not belong to target operator");
            }
        }
        if (req.chargerId() != null) {
            Charger charger = chargerRepository.findById(req.chargerId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Charger not found"));
            Station station = findStationOrThrow(charger.getStationId());
            if (!operatorId.equals(station.getOperatorPk())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Charger does not belong to target operator");
            }
        }
    }

    private boolean isActiveAt(Tariff tariff, Instant now) {
        return !tariff.getValidFrom().isAfter(now)
                && (tariff.getValidTo() == null || tariff.getValidTo().isAfter(now));
    }

    private Operator findOperatorOrThrow(Long operatorId) {
        return operatorRepository.findById(operatorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Operator not found"));
    }

    private Station findStationOrThrow(Long stationId) {
        return stationRepository.findById(stationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Station not found"));
    }

    private Charger findChargerOnStationOrThrow(Long stationId, Long chargerId) {
        Charger charger = chargerRepository.findById(chargerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Charger not found"));
        if (!charger.getStationId().equals(stationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Charger not found on station");
        }
        return charger;
    }

    private Operator resolveStationOperator(Station station) {
        Operator op = resolveStationOperatorOrNull(station);
        if (op == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Station has no registered operator owner");
        }
        return op;
    }

    private Operator resolveStationOperatorOrNull(Station station) {
        if (station.getOperatorPk() != null) {
            return operatorRepository.findById(station.getOperatorPk()).orElse(null);
        }
        return operatorRepository.findByOperatorCode(station.getOperatorId()).orElse(null);
    }

    private void verifyOperatorOwnership(Operator operator, StationUserPrincipal principal) {
        if (principal.isAdmin()) {
            return;
        }
        if (operator.getOwnerUserId() == null || !operator.getOwnerUserId().equals(principal.userId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You can only manage your own operators, stations, chargers, and tariffs");
        }
    }
}
