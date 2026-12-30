package com.openframe.client.service.rmm.osupdate.notification;

import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSeverity;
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

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateInstallFailedSpec implements NotificationTypeSpec<OsUpdateInstallFailedSpec.Seed> {

    static final AttrKey DEVICE_ID = AttrKey.of("deviceId");
    static final AttrKey DEVICE_NAME = AttrKey.of("deviceName");
    static final AttrKey OS_UPDATE_ID = AttrKey.of("osUpdateId");
    static final AttrKey OS_UPDATE_NAME = AttrKey.of("osUpdateName");
    static final AttrKey ERROR_CODE = AttrKey.of("errorCode");
    static final AttrKey FAILED_AT = AttrKey.of("failedAt");

    @Getter
    @AllArgsConstructor
    public static class Seed implements NotificationSeed {
        private final String deviceId;
        private final String deviceName;
        // Null = the update is not in the tenant's list any more.
        private final String osUpdateId;
        // The KB article when the update has one, else its name.
        private final String osUpdateName;
        // Null = the device gave no code.
        private final String errorCode;
        private final Instant failedAt;
        // User.id of the technician who asked for the install. Null = the policy's auto-update: the owners are told.
        private final String requestedBy;

        @Override
        public NotificationType type() {
            return OsUpdateNotificationType.OS_UPDATE_INSTALL_FAILED;
        }
    }

    @Override
    public NotificationType getType() {
        return OsUpdateNotificationType.OS_UPDATE_INSTALL_FAILED;
    }

    @Override
    public Class<Seed> getSeedClass() {
        return Seed.class;
    }

    @Override
    public Attrs attrs(Seed seed) {
        Instant failedAt = seed.getFailedAt();
        String failedAtText = failedAt == null ? null : failedAt.toString();
        return Attrs.of(Map.of())
                .with(DEVICE_ID, seed.getDeviceId())
                .with(DEVICE_NAME, seed.getDeviceName())
                .with(OS_UPDATE_ID, seed.getOsUpdateId())
                .with(OS_UPDATE_NAME, seed.getOsUpdateName())
                .with(ERROR_CODE, seed.getErrorCode())
                .with(FAILED_AT, failedAtText);
    }

    @Override
    public Optional<NotificationSettingGroup> getSettingsGroup() {
        return Optional.of(NotificationSettingGroup.OS_UPDATE_INSTALL_FAILED);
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
        String requestedBy = seed.getRequestedBy();
        if (requestedBy == null) {
            return Audience.allActive(UserRole.OWNER);
        }
        return Audience.users(requestedBy);
    }

    @Override
    public String composeTitle(Seed seed) {
        return "OS update failed on " + seed.getDeviceName();
    }

    @Override
    public String composeDescription(Seed seed) {
        String errorCode = seed.getErrorCode();
        String failure = errorCode == null ? "no error code" : "error " + errorCode;
        return seed.getOsUpdateName() + " did not install: " + failure;
    }
}
