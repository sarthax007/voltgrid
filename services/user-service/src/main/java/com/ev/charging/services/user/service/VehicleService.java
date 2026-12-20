package com.ev.charging.services.user.service;

import com.ev.charging.services.model.Vehicle;
import com.ev.charging.services.repository.VehicleRepository;
import com.ev.charging.services.user.dto.VehicleDto;
import com.ev.charging.services.user.dto.VehicleRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

@Service
@RequiredArgsConstructor
public class VehicleService {

    private final VehicleRepository vehicleRepository;

    public List<String> allowedConnectorTypes() {
        return Arrays.stream(Vehicle.ConnectorType.values())
                .map(Enum::name)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<VehicleDto> listForUser(Long userId) {
        return vehicleRepository.findByUserId(userId).stream()
                .map(VehicleDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public VehicleDto getOwnedVehicle(Long userId, Long vehicleId) {
        Vehicle vehicle = findOwnedOrThrow(userId, vehicleId);
        return VehicleDto.from(vehicle);
    }

    @Transactional
    public VehicleDto create(Long userId, VehicleRequest request) {
        Vehicle vehicle = new Vehicle();
        vehicle.setUserId(userId);
        vehicle.setMake(request.make());
        vehicle.setModel(request.model());
        vehicle.setLicensePlate(request.licensePlate());
        vehicle.setConnectorType(parseConnectorType(request.connectorType()));
        vehicle.setBatteryKwh(request.batteryKwh());
        return VehicleDto.from(vehicleRepository.save(vehicle));
    }

    @Transactional
    public VehicleDto update(Long userId, Long vehicleId, VehicleRequest request) {
        Vehicle vehicle = findOwnedOrThrow(userId, vehicleId);
        vehicle.setMake(request.make());
        vehicle.setModel(request.model());
        vehicle.setLicensePlate(request.licensePlate());
        vehicle.setConnectorType(parseConnectorType(request.connectorType()));
        vehicle.setBatteryKwh(request.batteryKwh());
        vehicle.setUpdatedAt(Instant.now());
        return VehicleDto.from(vehicleRepository.save(vehicle));
    }

    @Transactional
    public void delete(Long userId, Long vehicleId) {
        Vehicle vehicle = findOwnedOrThrow(userId, vehicleId);
        vehicleRepository.delete(vehicle);
    }

    private Vehicle findOwnedOrThrow(Long userId, Long vehicleId) {
        Vehicle vehicle = vehicleRepository.findById(vehicleId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vehicle not found"));
        if (!vehicle.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only manage your own vehicles");
        }
        return vehicle;
    }

    private Vehicle.ConnectorType parseConnectorType(String raw) {
        try {
            return Vehicle.ConnectorType.valueOf(raw.trim());
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid connectorType '" + raw + "'. Allowed values: " + allowedConnectorTypes());
        }
    }
}
