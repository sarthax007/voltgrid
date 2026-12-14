package com.ev.charging.shared.model;

import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

/**
 * Standard error response body shared across all services.
 * Passwords are never returned in any response.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ErrorBody {
    private String code;
    private String message;
    private long timestamp;
}