package com.openframe.api.mapper;

import java.time.DayOfWeek;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyGraphQLMapperTest {

    private final OsUpdatePolicyGraphQLMapper osUpdatePolicyGraphQLMapper = new OsUpdatePolicyGraphQLMapper();

    @Test
    void toCommand_input_itsNameSettingsAndDevices() {
        // setup
        OsUpdateInstallWindow installWindow = OsUpdateInstallWindow.builder()
                .daysOfWeek(List.of(DayOfWeek.SATURDAY)).fromTime("22:00").toTime("06:00").build();
        OsUpdatePolicyInput input = OsUpdatePolicyInput.builder()
                .name("Kiosks")
                .enabled(true)
                .restartDeadlineSeconds(86_400L)
                .restartCountdownSeconds(300)
                .installWindow(installWindow)
                .daysAfterRelease(7)
                .securityOnly(true)
                .machineIds(List.of("machine-1", "machine-2"))
                .build();

        // execution
        OsUpdatePolicyCommand command = osUpdatePolicyGraphQLMapper.toCommand(input);

        // verifications
        assertThat(command.getName()).isEqualTo("Kiosks");
        assertThat(command.isEnabled()).isTrue();
        assertThat(command.getRestartDeadlineSeconds()).isEqualTo(86_400L);
        assertThat(command.getRestartCountdownSeconds()).isEqualTo(300);
        assertThat(command.getInstallWindow()).isEqualTo(installWindow);
        assertThat(command.getDaysAfterRelease()).isEqualTo(7);
        assertThat(command.isSecurityOnly()).isTrue();
        assertThat(command.getMachineIds()).containsExactly("machine-1", "machine-2");
    }
}
