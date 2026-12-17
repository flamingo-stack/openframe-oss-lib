package com.openframe.api.instrumentation;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.InputArgument;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DateScalarConfig;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.JsonScalarConfig;
import com.openframe.api.config.LongScalarConfig;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.DeviceFilterOption;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.data.document.device.Machine;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = WindowsMdmInstrumentationDgsTest.GraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "openframe.fe-feature-flag.windows-mdm-profiles=false")
class WindowsMdmInstrumentationDgsTest {

    private static final DeviceFilterOption ONLINE = DeviceFilterOption.builder()
            .value("ONLINE").label("ONLINE").count(3).build();
    private static final DeviceFilterOption LOCKED = DeviceFilterOption.builder()
            .value("LOCKED").label("LOCKED").count(1).build();

    @Autowired private DgsQueryExecutor graphql;
    @Autowired private StubDevices devices;

    @Test
    void rootMdmQuery_withWindowsMdmOff_isRejected() {
        // execution
        ExecutionResult result = graphql.execute("{ mdmPlatforms { platform } }");

        // verifications
        assertThat(messages(result)).containsExactly(WindowsMdmInstrumentation.DISABLED_MESSAGE);
    }

    @Test
    void mdmMutation_withWindowsMdmOff_isRejected() {
        // execution
        ExecutionResult result = graphql.execute("mutation { revealRecoveryKey(machineId: \"pc-1\") { key } }");

        // verifications
        assertThat(messages(result)).containsExactly(WindowsMdmInstrumentation.DISABLED_MESSAGE);
    }

    @Test
    void machineMdm_withWindowsMdmOff_readsAsNoMdm() {
        // execution
        ExecutionResult result = graphql.execute("{ device(machineId: \"pc-1\") { machineId mdm { status } } }");

        // verifications
        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> device = field(result, "device");
        assertThat(device).containsEntry("machineId", "pc-1").containsEntry("mdm", null);
    }

    @Test
    void mdmFilterOptions_withWindowsMdmOff_areEmptyAndTheOthersStay() {
        // execution
        ExecutionResult result = graphql.execute(
                "{ deviceFilters { statuses { value } mdmStatuses { value } diskEncryptionStates { value } } }");

        // verifications
        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> filters = field(result, "deviceFilters");
        assertThat(filters.get("statuses")).isEqualTo(List.of(Map.of("value", "ONLINE")));
        assertThat(filters.get("mdmStatuses")).isEqualTo(List.of());
        assertThat(filters.get("diskEncryptionStates")).isEqualTo(List.of());
    }

    @Test
    void mdmFilterInput_withWindowsMdmOff_isRejectedBeforeTheQueryRuns() {
        // setup
        devices.calls = 0;

        // execution
        ExecutionResult result = graphql.execute(
                "{ deviceFilters(filter: { mdmStatuses: [LOCKED] }) { statuses { value } } }");

        // verifications
        assertThat(messages(result)).containsExactly(WindowsMdmInstrumentation.DISABLED_MESSAGE);
        assertThat(devices.calls).isZero();
    }

    @Test
    void emptyMdmFilterInput_withWindowsMdmOff_runsAsNoFilter() {
        // execution
        ExecutionResult result = graphql.execute(
                "{ deviceFilters(filter: { mdmStatuses: [], diskEncryptionStates: [] }) { statuses { value } } }");

        // verifications
        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> filters = field(result, "deviceFilters");
        assertThat(filters.get("statuses")).isEqualTo(List.of(Map.of("value", "ONLINE")));
    }

    private static List<String> messages(ExecutionResult result) {
        return result.getErrors().stream().map(GraphQLError::getMessage).toList();
    }

    private static Map<String, Object> field(ExecutionResult result, String name) {
        Map<String, Map<String, Object>> data = result.getData();
        return data.get(name);
    }

    @DgsComponent
    static class StubDevices {

        private int calls;

        @DgsQuery
        public DeviceFilters deviceFilters(@InputArgument DeviceFilterInput filter) {
            calls++;
            return DeviceFilters.builder()
                    .statuses(List.of(ONLINE))
                    .mdmStatuses(List.of(LOCKED))
                    .diskEncryptionStates(List.of(LOCKED))
                    .build();
        }

        @DgsQuery
        public Machine device(@InputArgument String machineId) {
            Machine machine = new Machine();
            machine.setMachineId(machineId);
            return machine;
        }

        @DgsData(parentType = "Machine", field = "mdm")
        public Map<String, Object> mdm() {
            return Map.of("status", "ENROLLED");
        }
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            JacksonAutoConfiguration.class})
    @Import({WindowsMdmInstrumentation.class, WindowsMdmProfilesFlag.class, GraphQLExceptionHandler.class,
            StubDevices.class, InstantScalarConfig.class, DateScalarConfig.class, LongScalarConfig.class,
            JsonScalarConfig.class})
    static class GraphQlApp {
    }
}
