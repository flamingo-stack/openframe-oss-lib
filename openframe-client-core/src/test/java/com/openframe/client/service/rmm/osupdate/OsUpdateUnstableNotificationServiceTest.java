package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.service.rmm.osupdate.notification.OsUpdateUnstableSpec;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.notification.NotificationEmitter;
import com.openframe.notification.NotificationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OsUpdateUnstableNotificationServiceTest {

    private static final String MACHINE_ID = "machine-1";

    @Mock private NotificationEmitter notificationEmitter;
    @Captor private ArgumentCaptor<NotificationRequest> requestCaptor;

    @InjectMocks private OsUpdateUnstableNotificationService osUpdateUnstableNotificationService;

    @Test
    void notifyUnstable_updateWithAKbInItsTitle_deviceNicknameKbScoreAndReasons() {
        // setup
        Machine machine = machine("Front desk");
        List<OsUpdateStabilityReason> reasons = List.of(OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.APP_CRASHES)
                .afterInstall(9)
                .expected(0.0)
                .penalty(2.0)
                .programs(List.of("DispatchPro.exe"))
                .build());
        OsUpdateStability stability = stability("2026-12 Cumulative Update for Windows 11 (KB5094471)", reasons);

        // execution
        osUpdateUnstableNotificationService.notifyUnstable(machine, List.of(stability));

        // verifications
        verify(notificationEmitter).notify(requestCaptor.capture());
        OsUpdateUnstableSpec.Seed seed = (OsUpdateUnstableSpec.Seed) requestCaptor.getValue().getSeed();
        assertThat(seed)
                .extracting(OsUpdateUnstableSpec.Seed::getDeviceId, OsUpdateUnstableSpec.Seed::getDeviceName,
                        OsUpdateUnstableSpec.Seed::getOsUpdateName, OsUpdateUnstableSpec.Seed::getScore,
                        OsUpdateUnstableSpec.Seed::getReasons)
                .containsExactly(MACHINE_ID, "Front desk", "KB5094471", 2.4, reasons);
    }

    @Test
    void notifyUnstable_noNicknameAndNoKbInTheTitle_hostnameAndTitle() {
        // setup
        Machine machine = machine(null);
        OsUpdateStability stability = stability("Intel - Display - 31.0.101.5186", List.of());

        // execution
        osUpdateUnstableNotificationService.notifyUnstable(machine, List.of(stability));

        // verifications
        verify(notificationEmitter).notify(requestCaptor.capture());
        OsUpdateUnstableSpec.Seed seed = (OsUpdateUnstableSpec.Seed) requestCaptor.getValue().getSeed();
        assertThat(seed.getDeviceName()).isEqualTo("HL-WS-110");
        assertThat(seed.getOsUpdateName()).isEqualTo("Intel - Display - 31.0.101.5186");
    }

    @Test
    void notifyUnstable_twoUpdates_oneNotificationEach() {
        // setup
        Machine machine = machine(null);
        List<OsUpdateStability> stabilities = List.of(stability("(KB1)", List.of()), stability("(KB2)", List.of()));

        // execution
        osUpdateUnstableNotificationService.notifyUnstable(machine, stabilities);

        // verifications
        verify(notificationEmitter, times(2)).notify(requestCaptor.capture());
        assertThat(requestCaptor.getAllValues())
                .extracting(request -> ((OsUpdateUnstableSpec.Seed) request.getSeed()).getOsUpdateName())
                .containsExactly("KB1", "KB2");
    }

    @Test
    void notifyUnstable_nothingUnstable_nothingSent() {
        // execution
        osUpdateUnstableNotificationService.notifyUnstable(machine(null), List.of());

        // verifications
        verifyNoInteractions(notificationEmitter);
    }

    private static Machine machine(String nickname) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setHostname("HL-WS-110");
        machine.setNickname(nickname);
        return machine;
    }

    private static OsUpdateStability stability(String title, List<OsUpdateStabilityReason> reasons) {
        return OsUpdateStability.builder()
                .machineId(MACHINE_ID)
                .identifier("cu-1:200")
                .title(title)
                .score(2.4)
                .reasons(reasons)
                .build();
    }
}
