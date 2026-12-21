package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.model.Notification.Channel;
import org.springframework.stereotype.Component;

@Component
public class InAppChannelSender extends AbstractChannelSender {

    public InAppChannelSender(NotificationProperties properties) {
        super(Channel.IN_APP, () -> properties.getChannels().isInAppEnabled());
    }
}
