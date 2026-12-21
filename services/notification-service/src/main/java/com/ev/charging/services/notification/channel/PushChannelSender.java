package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.model.Notification.Channel;
import org.springframework.stereotype.Component;

@Component
public class PushChannelSender extends AbstractChannelSender {

    public PushChannelSender(NotificationProperties properties) {
        super(Channel.PUSH, () -> properties.getChannels().isPushEnabled());
    }
}
