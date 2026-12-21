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

// Tells the owners that a device runs worse after an OS update than before it.
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateUnstableNotificationService {

    private static final Pattern KB_ARTICLE = Pattern.compile("KB\\d+");

    private final NotificationEmitter notificationEmitter;

    // One notification for all the installs: they are one device going unstable, often one restart of a batch.
    public void notifyUnstable(Machine machine, List<OsUpdateStability> unstableStabilities) {
        if (unstableStabilities.isEmpty()) {
            return;
        }
        List<OsUpdateStability> byInstall = unstableStabilities.stream()
                .sorted(Comparator.comparing(OsUpdateStability::getInstalledAt)
                        .thenComparing(OsUpdateStability::getIdentifier))
                .toList();
        OsUpdateStability worst = byInstall.stream()
                .min(Comparator.comparing(OsUpdateStability::getScore))
                .orElseThrow();
        OsUpdateUnstableSpec.Seed seed = new OsUpdateUnstableSpec.Seed(machine.getMachineId(), machine.preferredName(),
                nameOf(byInstall), worst.getScore(), worst.getReasons());
        notificationEmitter.notify(NotificationRequest.of(seed));
    }

    // The first update, then how many more were installed with it.
    private static String nameOf(List<OsUpdateStability> byInstall) {
        String first = nameOf(byInstall.getFirst());
        int more = byInstall.size() - 1;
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
