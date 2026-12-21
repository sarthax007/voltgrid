package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.model.Notification.Channel;

/**
 * Pluggable delivery adapter for a specific notification {@link Channel}.
 */
public interface NotificationChannelSender {

    Channel channel();

    void send(Notification notification) throws ChannelDeliveryException;
}
