package com.openframe.client.service.rmm.osupdate.notification;

import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.notification.spec.AudienceResolver;
import com.openframe.notification.spec.NotificationEntityRef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OsUpdateUnstableSpecTest {

    private static final String DEVICE_ID = "machine-1";
    private static final String DEVICE_NAME = "HL-WS-110";
    private static final String KB = "KB5094471";
    private static final String OWNER_ID = "owner-1";

    private final OsUpdateUnstableSpec spec = new OsUpdateUnstableSpec();

    @Test
    void type_seedAndSpec_routeToOsUpdateUnstable() {
        // setup
        OsUpdateUnstableSpec.Seed seed = seed(List.of(appCrashes()));

        // execution
        Class<OsUpdateUnstableSpec.Seed> seedClass = spec.getSeedClass();

        // verifications
        assertThat(seed.type()).isEqualTo(OsUpdateNotificationType.OS_UPDATE_UNSTABLE);
        assertThat(spec.getType()).isEqualTo(OsUpdateNotificationType.OS_UPDATE_UNSTABLE);
        assertThat(seedClass).isEqualTo(OsUpdateUnstableSpec.Seed.class);
    }

    @Test
    void getSettingsGroup_spec_mutedByItsOwnCheckbox() {
        // execution
        Optional<NotificationSettingGroup> settingsGroup = spec.getSettingsGroup();

        // verifications
        assertThat(settingsGroup).contains(NotificationSettingGroup.OS_UPDATE_UNSTABLE);
    }

    @Test
    void attrs_seed_carryDeviceUpdateAndScore() {
        // setup
        OsUpdateUnstableSpec.Seed seed = seed(List.of(appCrashes()));

        // execution
        Map<String, String> stored = spec.attrs(seed).asMap();

        // verifications
        assertThat(stored).isEqualTo(Map.of(
                "deviceId", DEVICE_ID,
                "deviceName", DEVICE_NAME,
                "osUpdateName", KB,
                "score", "2.4"));
    }

    @Test
    void audience_anyUnstableUpdate_theActiveOwners() {
        // setup
        OsUpdateUnstableSpec.Seed seed = seed(List.of(appCrashes()));
        UserRepository users = mock(UserRepository.class);
        User owner = new User();
        owner.setId(OWNER_ID);
        owner.setRoles(List.of(UserRole.OWNER));
        owner.setStatus(UserStatus.ACTIVE);
        when(users.findByRolesInAndStatus(List.of(UserRole.OWNER), UserStatus.ACTIVE)).thenReturn(List.of(owner));

        // execution
        Set<String> notified = new AudienceResolver(users).resolve(spec.audience(seed)).getUsers();

        // verifications
        assertThat(notified).containsExactly(OWNER_ID);
    }

    @Test
    void composeTitleAndDescription_crashesAndABlueScreen_deviceUpdateScoreAndEachFailure() {
        // setup
        OsUpdateStabilityReason blueScreen = OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.BLUE_SCREEN)
                .afterInstall(1)
                .expected(0.0)
                .firstDay(1)
                .penalty(3.0)
                .programs(List.of())
                .build();
        OsUpdateUnstableSpec.Seed seed = seed(List.of(appCrashes(), blueScreen));

        // execution
        String title = spec.composeTitle(seed);
        String description = spec.composeDescription(seed);

        // verifications
        assertThat(title).isEqualTo("HL-WS-110 is unstable after KB5094471");
        assertThat(description).isEqualTo("Its stability score there is 2.4 of 10: 9 app crashes, about 0.0 expected,"
                + " most by DispatchPro.exe; 1 blue screens, about 0.0 expected.");
    }

    @Test
    void composeDescription_rolledBack_saysTheUpdateWasUninstalled() {
        // setup
        OsUpdateStabilityReason rolledBack = OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.ROLLED_BACK)
                .penalty(8.0)
                .programs(List.of())
                .build();

        // execution
        String description = spec.composeDescription(seed(List.of(rolledBack)));

        // verifications
        assertThat(description).isEqualTo("Its stability score there is 2.4 of 10: the update was uninstalled.");
    }

    @Test
    void categoryEntityAndSeverity_seed_softwareDeviceWarning() {
        // setup
        OsUpdateUnstableSpec.Seed seed = seed(List.of(appCrashes()));

        // execution
        NotificationCategory category = spec.category(seed);
        Optional<NotificationEntityRef> entity = spec.entity(seed);
        NotificationSeverity severity = spec.severity(seed);

        // verifications
        assertThat(category).isEqualTo(NotificationCategory.SOFTWARE);
        assertThat(entity).isPresent();
        assertThat(entity.get().getType()).isEqualTo(NotificationEntityType.DEVICE);
        assertThat(entity.get().getId()).isEqualTo(DEVICE_ID);
        assertThat(severity).isEqualTo(NotificationSeverity.WARNING);
    }

    private static OsUpdateStabilityReason appCrashes() {
        return OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.APP_CRASHES)
                .afterInstall(9)
                .expected(0.0)
                .penalty(2.0)
                .programs(List.of("DispatchPro.exe"))
                .build();
    }

    private static OsUpdateUnstableSpec.Seed seed(List<OsUpdateStabilityReason> reasons) {
        return new OsUpdateUnstableSpec.Seed(DEVICE_ID, DEVICE_NAME, KB, 2.4, reasons);
    }
}
