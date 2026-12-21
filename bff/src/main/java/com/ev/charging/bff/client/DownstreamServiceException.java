package com.ev.charging.bff.client;

import org.springframework.http.HttpStatusCode;

/**
 * Raised when a critical downstream service call fails or times out and cannot be degraded.
 */
public class DownstreamServiceException extends RuntimeException {

    private final String service;
    private final HttpStatusCode status;
    private final String code;

    public DownstreamServiceException(String service, HttpStatusCode status, String code, String message) {
        super(message);
        this.service = service;
        this.status = status;
        this.code = code;
    }

    public String getService() {
        return service;
    }

    public HttpStatusCode getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
