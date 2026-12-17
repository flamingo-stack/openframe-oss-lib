package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.internal.DefaultInputObjectMapper;
import com.netflix.graphql.dgs.internal.InputObjectMapper;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyAllAssignableDevicesInputBindingTest {

    private final InputObjectMapper inputObjectMapper = new DefaultInputObjectMapper();

    @Test
    void allAssignableDevices_filterWithAnMdmStateAndASearch_boundWithTheMdmState() {
        // setup
        Map<String, Object> filter = Map.of(
                "statuses", List.of("MANAGED"),
                "osTypes", List.of("WINDOWS"),
                "organizationIds", List.of("org-1"),
                "mdmStatuses", List.of("LOCKED"));
        Map<String, Object> allAssignableDevices = Map.of("filter", filter, "search", "host");
        DeviceFilterInput expectedFilter = DeviceFilterInput.builder()
                .statuses(List.of(DeviceStatus.MANAGED))
                .osTypes(List.of(OsType.WINDOWS))
                .organizationIds(List.of("org-1"))
                .mdmStatuses(List.of(DeviceMdmStatus.LOCKED))
                .build();

        // execution
        OsUpdatePolicyAllAssignableDevicesInput bound =
                inputObjectMapper.mapToJavaObject(allAssignableDevices, OsUpdatePolicyAllAssignableDevicesInput.class);

        // verifications
        assertThat(bound.getFilter()).isEqualTo(expectedFilter);
        assertThat(bound.getSearch()).isEqualTo("host");
    }

    @Test
    void allAssignableDevices_neitherFilterNorSearch_boundAsAskedForAndNotAsAbsent() {
        // setup
        Map<String, Object> allAssignableDevices = Map.of();
        OsUpdatePolicyAllAssignableDevicesInput neitherFilterNorSearch = new OsUpdatePolicyAllAssignableDevicesInput();

        // execution
        OsUpdatePolicyAllAssignableDevicesInput bound =
                inputObjectMapper.mapToJavaObject(allAssignableDevices, OsUpdatePolicyAllAssignableDevicesInput.class);

        // verifications
        assertThat(bound).isEqualTo(neitherFilterNorSearch);
    }
}
