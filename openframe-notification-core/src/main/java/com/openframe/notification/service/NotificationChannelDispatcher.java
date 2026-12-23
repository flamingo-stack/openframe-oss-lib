package com.openframe.notification.service;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.notification.channel.NotificationChannel;
import com.openframe.notification.config.NotificationChannelExecutorConfig;
import com.openframe.core.access.SystemJob;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * A separate bean, not a method on NotificationBroadcaster: @Async only fires through a Spring proxy,
 * so a self-invoked @Async method would run inline on the caller's thread — the very thing this moves
 * off it. A channel does blocking network I/O; the notification is already persisted and on the socket.
 */
@Service
@Slf4j
public class NotificationChannelDispatcher {

    private final List<NotificationChannel> channels;

    public NotificationChannelDispatcher(List<NotificationChannel> channels) {
        this.channels = channels;
        log.info("Notification out-of-band channels active: {}",
                channels.stream().map(NotificationChannel::name).toList());
    }

    @Async(NotificationChannelExecutorConfig.CHANNEL_EXECUTOR)
    public void dispatch(Set<String> userIds, Notification notification, NotificationCategory category) {
        if (channels.isEmpty()) {
            return;
        }
        // The audience arrives pre-filtered by settings (NotificationBroadcaster) — do not re-add a mute here.
        // Delivery runs on the channel executor with no caller, after the audience was decided: system work.
        SystemJob.run(() -> channels.forEach(channel ->
                userIds.forEach(userId -> deliverSafely(channel, userId, notification, category))));
    }

    private void deliverSafely(NotificationChannel channel, String userId, Notification saved,
                               NotificationCategory category) {
        try {
            channel.deliver(userId, saved, category);
        } catch (RuntimeException ex) {
            log.warn("Channel {} failed for user={} on notification {} — swallowed, in-app delivery is unaffected: {}",
                    channel.name(), userId, saved.getId(), ex.getMessage());
        }
    }
}
