package com.ev.charging.shared.model;

import lombok.AllArgsConstructor;
import lombok.Data;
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
    private String traceId;
    private long timestamp;

    public ErrorBody(String code, String message, String traceId) {
        this.code = code;
        this.message = message;
        this.traceId = traceId;
        this.timestamp = System.currentTimeMillis();
    }
}