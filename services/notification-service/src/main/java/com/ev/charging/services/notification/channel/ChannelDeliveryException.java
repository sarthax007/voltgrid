package com.ev.charging.services.notification.channel;

/**
 * Thrown when a notification channel adapter fails transiently or permanently during delivery.
 */
public class ChannelDeliveryException extends RuntimeException {

    public ChannelDeliveryException(String message) {
        super(message);
    }

    public ChannelDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
