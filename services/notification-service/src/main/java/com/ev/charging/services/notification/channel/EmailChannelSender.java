package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.model.Notification.Channel;
import org.springframework.stereotype.Component;

@Component
public class EmailChannelSender extends AbstractChannelSender {

    public EmailChannelSender(NotificationProperties properties) {
        super(Channel.EMAIL, () -> properties.getChannels().isEmailEnabled());
    }
}
