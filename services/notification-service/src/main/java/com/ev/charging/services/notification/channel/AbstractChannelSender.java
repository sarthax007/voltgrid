package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.model.Notification.Channel;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Base channel adapter supporting deterministic delivery recording and controllable fault injection
 * for transient failure and retry testing without blocking other channels.
 */
@Slf4j
public abstract class AbstractChannelSender implements NotificationChannelSender {

    private final Channel channel;
    private final BooleanSupplier enabledSupplier;
    private final AtomicInteger failNextAttempts = new AtomicInteger(0);
    private final AtomicBoolean alwaysFail = new AtomicBoolean(false);
    private final List<Long> deliveredNotificationIds = new CopyOnWriteArrayList<>();

    protected AbstractChannelSender(Channel channel, BooleanSupplier enabledSupplier) {
        this.channel = channel;
        this.enabledSupplier = enabledSupplier;
    }

    @Override
    public Channel channel() {
        return channel;
    }

    @Override
    public void send(Notification notification) {
        if (!enabledSupplier.getAsBoolean()) {
            throw new ChannelDeliveryException(channel + " channel is disabled");
        }
        if (alwaysFail.get()) {
            throw new ChannelDeliveryException("Simulated permanent failure on channel " + channel);
        }
        int remainingFailures = failNextAttempts.getAndUpdate(v -> v > 0 ? v - 1 : 0);
        if (remainingFailures > 0) {
            throw new ChannelDeliveryException("Simulated transient gateway error on channel " + channel);
        }
        deliver(notification);
        if (notification.getId() != null) {
            deliveredNotificationIds.add(notification.getId());
        }
    }

    protected void deliver(Notification notification) {
        log.info("Dispatched {} notification id={} template={} userId={} operatorId={} subject='{}'",
                channel, notification.getId(), notification.getTemplateCode(),
                notification.getUserId(), notification.getOperatorId(), notification.getSubject());
    }

    public void failNextAttempts(int count) {
        failNextAttempts.set(Math.max(0, count));
    }

    public void setAlwaysFail(boolean fail) {
        alwaysFail.set(fail);
    }

    public void resetTestState() {
        failNextAttempts.set(0);
        alwaysFail.set(false);
        deliveredNotificationIds.clear();
    }

    public List<Long> getDeliveredNotificationIds() {
        return List.copyOf(deliveredNotificationIds);
    }
}
