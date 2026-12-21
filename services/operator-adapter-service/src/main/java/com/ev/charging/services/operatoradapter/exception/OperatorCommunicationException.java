package com.ev.charging.services.operatoradapter.exception;

/**
 * Thrown when communicating with an external charging operator fails or times out,
 * triggering Resilience4j circuit breaker and fallback handling.
 */
public class OperatorCommunicationException extends RuntimeException {

    private final String operatorCode;

    public OperatorCommunicationException(String operatorCode, String message) {
        super(message);
        this.operatorCode = operatorCode;
    }

    public OperatorCommunicationException(String operatorCode, String message, Throwable cause) {
        super(message, cause);
        this.operatorCode = operatorCode;
    }

    public String getOperatorCode() {
        return operatorCode;
    }
}
