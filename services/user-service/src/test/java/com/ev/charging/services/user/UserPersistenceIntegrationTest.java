package com.ev.charging.services.user;

import com.ev.charging.services.model.User;
import com.ev.charging.services.model.Vehicle;
import com.ev.charging.services.repository.UserRepository;
import com.ev.charging.services.repository.VehicleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092"
})
class UserPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private VehicleRepository vehicleRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsUserAndVehicleInIsolatedUserSchema() {
        User user = User.of("driver.task2@voltgrid.in", "$2a$10$hash", User.Role.DRIVER, "driver_task2");
        user.setPhone("+919876543210");
        User savedUser = userRepository.save(user);

        assertThat(savedUser.getId()).isNotNull();
        User loadedUser = userRepository.findByEmail("driver.task2@voltgrid.in");
        assertThat(loadedUser).isNotNull();
        assertThat(loadedUser.getPhone()).isEqualTo("+919876543210");

        Vehicle vehicle = new Vehicle();
        vehicle.setUserId(savedUser.getId());
        vehicle.setMake("Tata");
        vehicle.setModel("Nexon EV");
        vehicle.setLicensePlate("MH12AB1234");
        vehicle.setConnectorType(Vehicle.ConnectorType.CCS2);
        vehicle.setBatteryKwh(new BigDecimal("40.50"));
        Vehicle savedVehicle = vehicleRepository.save(vehicle);

        List<Vehicle> userVehicles = vehicleRepository.findByUserId(savedUser.getId());
        assertThat(userVehicles).hasSize(1);
        assertThat(userVehicles.getFirst().getId()).isEqualTo(savedVehicle.getId());
        assertThat(userVehicles.getFirst().getConnectorType()).isEqualTo(Vehicle.ConnectorType.CCS2);

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("user_schema");
    }

    @Test
    void vehicleForeignKeyRejectsMissingUser() {
        Vehicle orphan = new Vehicle();
        orphan.setUserId(999999L);
        orphan.setConnectorType(Vehicle.ConnectorType.CCS2);
        orphan.setBatteryKwh(new BigDecimal("30.00"));

        assertThatThrownBy(() -> vehicleRepository.saveAndFlush(orphan))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
