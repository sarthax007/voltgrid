package com.ev.charging.services.reservation.lock;

import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for distributed Redis reservation slot locks.
 */
@Data
@Validated
@ConfigurationProperties(prefix = "reservation.lock")
public class ReservationLockProperties {

    @Min(1)
    private long ttlSeconds = 180;
}
