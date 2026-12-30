package com.openframe.client.service.rmm.osupdate.notification;

import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.user.UserRole;
import com.openframe.notification.spec.AttrKey;
import com.openframe.notification.spec.Attrs;
import com.openframe.notification.spec.Audience;
import com.openframe.notification.spec.NotificationEntityRef;
import com.openframe.notification.spec.NotificationSeed;
import com.openframe.notification.spec.NotificationType;
import com.openframe.notification.spec.NotificationTypeSpec;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateUnstableSpec implements NotificationTypeSpec<OsUpdateUnstableSpec.Seed> {

    static final AttrKey DEVICE_ID = AttrKey.of("deviceId");
    static final AttrKey DEVICE_NAME = AttrKey.of("deviceName");
    static final AttrKey OS_UPDATE_NAME = AttrKey.of("osUpdateName");
    static final AttrKey SCORE = AttrKey.of("score");

    @Getter
    @AllArgsConstructor
    public static class Seed implements NotificationSeed {
        private final String deviceId;
        private final String deviceName;
        // The KB article when the update has one, else its title.
        private final String osUpdateName;
        // 1 (broke the device) to 10 (stable).
        private final double score;
        private final List<OsUpdateStabilityReason> reasons;

        @Override
        public NotificationType type() {
            return OsUpdateNotificationType.OS_UPDATE_UNSTABLE;
        }
    }

    @Override
    public NotificationType getType() {
        return OsUpdateNotificationType.OS_UPDATE_UNSTABLE;
    }

    @Override
    public Class<Seed> getSeedClass() {
        return Seed.class;
    }

    @Override
    public Attrs attrs(Seed seed) {
        return Attrs.of(Map.of())
                .with(DEVICE_ID, seed.getDeviceId())
                .with(DEVICE_NAME, seed.getDeviceName())
                .with(OS_UPDATE_NAME, seed.getOsUpdateName())
                .with(SCORE, String.valueOf(seed.getScore()));
    }

    @Override
    public Optional<NotificationSettingGroup> getSettingsGroup() {
        return Optional.of(NotificationSettingGroup.OS_UPDATE_UNSTABLE);
    }

    @Override
    public NotificationCategory category(Seed seed) {
        return NotificationCategory.SOFTWARE;
    }

    @Override
    public Optional<NotificationEntityRef> entity(Seed seed) {
        return NotificationEntityRef.of(NotificationEntityType.DEVICE, seed.getDeviceId());
    }

    @Override
    public NotificationSeverity severity(Seed seed) {
        return NotificationSeverity.WARNING;
    }

    @Override
    public Optional<String> getApplePushCategory() {
        return Optional.empty();
    }

    @Override
    public Audience audience(Seed seed) {
        return Audience.allActive(UserRole.OWNER);
    }

    @Override
    public String composeTitle(Seed seed) {
        return seed.getDeviceName() + " is unstable after " + seed.getOsUpdateName();
    }

    @Override
    public String composeDescription(Seed seed) {
        String failures = seed.getReasons().stream()
                .map(OsUpdateUnstableSpec::describe)
                .collect(Collectors.joining("; "));
        String scoreText = "Its stability score there is " + seed.getScore() + " of 10";
        return failures.isEmpty() ? scoreText + "." : scoreText + ": " + failures + ".";
    }

    private static String describe(OsUpdateStabilityReason reason) {
        return switch (reason.getType()) {
            case BLUE_SCREEN -> countText(reason, "blue screens");
            case UNEXPECTED_SHUTDOWN -> countText(reason, "unexpected shutdowns");
            case APP_CRASHES -> countText(reason, "app crashes") + programsText(reason.getPrograms());
            case ROLLED_BACK -> "the update was uninstalled";
        };
    }

    private static String countText(OsUpdateStabilityReason reason, String failures) {
        return reason.getAfterInstall() + " " + failures + ", about " + reason.getExpected() + " expected";
    }

    private static String programsText(List<String> programs) {
        if (CollectionUtils.isEmpty(programs)) {
            return "";
        }
        return ", most by " + String.join(", ", programs);
    }
}
