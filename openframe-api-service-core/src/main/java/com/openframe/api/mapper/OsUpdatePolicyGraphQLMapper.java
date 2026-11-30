package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyGraphQLMapper {

    public OsUpdatePolicyCommand toCommand(OsUpdatePolicyInput osUpdatePolicyInput) {
        return OsUpdatePolicyCommand.builder()
                .name(osUpdatePolicyInput.getName())
                .enabled(osUpdatePolicyInput.isEnabled())
                .restartDeadlineSeconds(osUpdatePolicyInput.getRestartDeadlineSeconds())
                .restartCountdownSeconds(osUpdatePolicyInput.getRestartCountdownSeconds())
                .installWindow(osUpdatePolicyInput.getInstallWindow())
                .daysAfterRelease(osUpdatePolicyInput.getDaysAfterRelease())
                .securityOnly(osUpdatePolicyInput.isSecurityOnly())
                .machineIds(osUpdatePolicyInput.getMachineIds())
                .build();
    }
}
