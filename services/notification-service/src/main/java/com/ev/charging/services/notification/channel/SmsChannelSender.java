package com.ev.charging.services.notification.channel;

import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.model.Notification.Channel;
import org.springframework.stereotype.Component;

@Component
public class SmsChannelSender extends AbstractChannelSender {

    public SmsChannelSender(NotificationProperties properties) {
        super(Channel.SMS, () -> properties.getChannels().isSmsEnabled());
    }
}
