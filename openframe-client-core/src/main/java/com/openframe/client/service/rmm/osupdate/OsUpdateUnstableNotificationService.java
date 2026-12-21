package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.service.rmm.osupdate.notification.OsUpdateUnstableSpec;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.notification.NotificationEmitter;
import com.openframe.notification.NotificationRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Tells the owners that a device runs worse after an OS update than before it.
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateUnstableNotificationService {

    private static final Pattern KB_ARTICLE = Pattern.compile("KB\\d+");

    private final NotificationEmitter notificationEmitter;

    public void notifyUnstable(Machine machine, List<OsUpdateStability> unstableStabilities) {
        String deviceName = machine.preferredName();
        unstableStabilities.forEach(stability -> notifyUnstable(machine.getMachineId(), deviceName, stability));
    }

    private void notifyUnstable(String machineId, String deviceName, OsUpdateStability stability) {
        OsUpdateUnstableSpec.Seed seed = new OsUpdateUnstableSpec.Seed(machineId, deviceName, nameOf(stability),
                stability.getScore(), stability.getReasons());
        notificationEmitter.notify(NotificationRequest.of(seed));
    }

    private static String nameOf(OsUpdateStability stability) {
        String title = stability.getTitle();
        if (title == null) {
            return stability.getIdentifier();
        }
        Matcher kbArticle = KB_ARTICLE.matcher(title);
        return kbArticle.find() ? kbArticle.group() : title;
    }
}
