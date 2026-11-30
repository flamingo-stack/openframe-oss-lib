package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyGraphQLMapperTest {

    private final OsUpdatePolicyGraphQLMapper osUpdatePolicyGraphQLMapper = new OsUpdatePolicyGraphQLMapper();

    @Test
    void toCommand_input_itsNameAndDevices() {
        // setup
        OsUpdatePolicyInput input = OsUpdatePolicyInput.builder()
                .name("Kiosks")
                .machineIds(List.of("machine-1", "machine-2"))
                .build();

        // execution
        OsUpdatePolicyCommand command = osUpdatePolicyGraphQLMapper.toCommand(input);

        // verifications
        assertThat(command.getName()).isEqualTo("Kiosks");
        assertThat(command.getMachineIds()).containsExactly("machine-1", "machine-2");
    }
}
