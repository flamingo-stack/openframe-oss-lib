package com.openframe.data.document.tool;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolConnectionTest {

    @Test
    void machineIdByAgentToolId_twoDevicesWithTheSameToolId_keepsTheNewest() {
        // setup
        List<ToolConnection> newestFirst = List.of(connection("machine-new"), connection("machine-old"));

        // execution
        Map<String, String> machineIdByAgentToolId = ToolConnection.machineIdByAgentToolId(newestFirst);

        // verifications
        assertThat(machineIdByAgentToolId).isEqualTo(Map.of("42", "machine-new"));
    }

    private static ToolConnection connection(String machineId) {
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId("42");
        connection.setMachineId(machineId);
        return connection;
    }
}
