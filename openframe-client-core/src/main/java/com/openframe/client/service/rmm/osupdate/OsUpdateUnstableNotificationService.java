package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.service.rmm.osupdate.notification.OsUpdateUnstableSpec;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.notification.NotificationEmitter;
import com.openframe.notification.NotificationRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Tells the owners that a device runs worse after OS updates than before them.
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateUnstableNotificationService {

    private static final Pattern KB_ARTICLE = Pattern.compile("KB\\d+");

    private final NotificationEmitter notificationEmitter;

    // One notification for the batch, oldest install first. An empty batch tells nothing.
    public void notifyUnstable(Machine machine, List<OsUpdateStability> batch) {
        if (batch.isEmpty()) {
            return;
        }
        OsUpdateStability worst = findWorst(batch);
        OsUpdateUnstableSpec.Seed seed = new OsUpdateUnstableSpec.Seed(machine.getMachineId(), machine.preferredName(),
                nameOf(batch), worst.getScore(), worst.getReasons());
        notificationEmitter.notify(NotificationRequest.of(seed));
    }

    private static OsUpdateStability findWorst(List<OsUpdateStability> batch) {
        return batch.stream()
                .min(Comparator.comparing(OsUpdateStability::getScore))
                .orElseThrow();
    }

    // The first update, then how many more were installed with it.
    private static String nameOf(List<OsUpdateStability> batch) {
        String first = nameOf(batch.getFirst());
        int more = batch.size() - 1;
        return more == 0 ? first : first + " and " + more + " more";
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
