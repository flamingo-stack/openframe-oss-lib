package com.openframe.client.service.rmm.osupdate.notification;

import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.notification.spec.Audience;
import com.openframe.notification.spec.AudienceResolver;
import com.openframe.notification.spec.NotificationEntityRef;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OsUpdateInstallFailedSpecTest {

    private static final String DEVICE_ID = "machine-1";
    private static final String DEVICE_NAME = "Reception PC";
    private static final String OS_UPDATE_ID = "os-update-1";
    private static final String KB = "KB5034441";
    private static final String ERROR_CODE = "0x80070002";
    private static final Instant FAILED_AT = Instant.parse("2026-12-10T02:10:00Z");
    private static final String TECHNICIAN_ID = "user-1";
    private static final String OWNER_ID = "owner-1";

    private final OsUpdateInstallFailedSpec spec = new OsUpdateInstallFailedSpec();

    @Test
    void type_seedAndSpec_routeToOsUpdateInstallFailed() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, TECHNICIAN_ID);

        // execution
        Class<OsUpdateInstallFailedSpec.Seed> seedClass = spec.getSeedClass();

        // verifications
        assertThat(seed.type()).isEqualTo(OsUpdateNotificationType.OS_UPDATE_INSTALL_FAILED);
        assertThat(spec.getType()).isEqualTo(OsUpdateNotificationType.OS_UPDATE_INSTALL_FAILED);
        assertThat(seedClass).isEqualTo(OsUpdateInstallFailedSpec.Seed.class);
    }

    @Test
    void getSettingsGroup_spec_mutedByItsOwnCheckbox() {
        // execution
        Optional<NotificationSettingGroup> settingsGroup = spec.getSettingsGroup();

        // verifications
        assertThat(settingsGroup).contains(NotificationSettingGroup.OS_UPDATE_INSTALL_FAILED);
    }

    @Test
    void attrs_seed_carryDeviceUpdateCodeAndFailureTime() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, TECHNICIAN_ID);

        // execution
        Map<String, String> stored = spec.attrs(seed).asMap();

        // verifications
        assertThat(stored).isEqualTo(Map.of(
                "deviceId", DEVICE_ID,
                "deviceName", DEVICE_NAME,
                "osUpdateId", OS_UPDATE_ID,
                "osUpdateName", KB,
                "errorCode", ERROR_CODE,
                "failedAt", "2026-12-10T02:10:00Z"));
    }

    @Test
    void audience_technicianWhoAskedForTheInstall_onlyThem() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, TECHNICIAN_ID);
        UserRepository users = mock(UserRepository.class);

        // execution
        Audience audience = spec.audience(seed);

        // verifications
        Set<String> notified = new AudienceResolver(users).resolve(audience).getUsers();
        assertThat(notified).containsExactly(TECHNICIAN_ID);
    }

    @Test
    void audience_autoUpdateOfAPolicy_theActiveOwners() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, null);
        UserRepository users = mock(UserRepository.class);
        when(users.findByRolesInAndStatus(List.of(UserRole.OWNER), UserStatus.ACTIVE))
                .thenReturn(List.of(activeOwner()));

        // execution
        Audience audience = spec.audience(seed);

        // verifications
        Set<String> notified = new AudienceResolver(users).resolve(audience).getUsers();
        assertThat(notified).containsExactly(OWNER_ID);
    }

    @Test
    void composeTitleAndDescription_seed_deviceUpdateAndErrorCode() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, TECHNICIAN_ID);

        // execution
        String title = spec.composeTitle(seed);
        String description = spec.composeDescription(seed);

        // verifications
        assertThat(title).isEqualTo("OS update failed on Reception PC");
        assertThat(description).isEqualTo("KB5034441 did not install: error 0x80070002");
    }

    @Test
    void composeDescription_noErrorCode_saysSo() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(null, TECHNICIAN_ID);

        // execution
        String description = spec.composeDescription(seed);

        // verifications
        assertThat(description).isEqualTo("KB5034441 did not install: no error code");
    }

    @Test
    void categoryEntityAndSeverity_seed_softwareDeviceWarning() {
        // setup
        OsUpdateInstallFailedSpec.Seed seed = seed(ERROR_CODE, TECHNICIAN_ID);

        // execution
        Optional<NotificationEntityRef> entity = spec.entity(seed);

        // verifications
        assertThat(entity).isPresent();
        assertThat(entity.get().getType()).isEqualTo(NotificationEntityType.DEVICE);
        assertThat(entity.get().getId()).isEqualTo(DEVICE_ID);
        assertThat(spec.category(seed)).isEqualTo(NotificationCategory.SOFTWARE);
        assertThat(spec.severity(seed)).isEqualTo(NotificationSeverity.WARNING);
    }

    private static OsUpdateInstallFailedSpec.Seed seed(String errorCode, String requestedBy) {
        return new OsUpdateInstallFailedSpec.Seed(DEVICE_ID, DEVICE_NAME, OS_UPDATE_ID, KB, errorCode, FAILED_AT,
                requestedBy);
    }

    private static User activeOwner() {
        User user = new User();
        user.setId(OWNER_ID);
        user.setRoles(List.of(UserRole.OWNER));
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }
}
