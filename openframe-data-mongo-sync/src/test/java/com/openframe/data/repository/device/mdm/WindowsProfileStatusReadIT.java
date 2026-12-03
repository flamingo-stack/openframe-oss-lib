package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;
import java.util.UUID;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Tag("integration")
@Execution(CONCURRENT)
@SpringBootTest(classes = WindowsProfileStatusReadIT.TestApplication.class)
class WindowsProfileStatusReadIT extends BaseMongoIntegrationTest {

    private static final String SELECTED = "selected";
    private static final String OUTSIDE = "outside";

    @Autowired
    private MongoTemplate mongo;

    @Autowired
    private WindowsProfileStatusReadRepository statuses;

    @Test
    void page_restrictsTenantCustomerAndCurrentHostBeforeLimit() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profileId = profile(tenant);
        device(tenant, profileId, "01-moved", OUTSIDE, 1, FAILED);
        device(tenant, profileId, "02-first", SELECTED, 2, FAILED);
        device(tenant, profileId, "03-second", SELECTED, 3, FAILED);
        device(tenant, profileId, "04-verified", SELECTED, 4, VERIFIED);
        device(UUID.randomUUID().toString(), profileId, "00-foreign", SELECTED, 5, FAILED);
        status(tenant, profileId, "02-first", 99, FAILED);

        // execution
        var first = statuses.page(tenant, profileId, List.of(FAILED), null, 1);
        var second = statuses.page(tenant, profileId, List.of(FAILED), "02-first", 1);
        var counts = statuses.counts(tenant, List.of(profileId));

        // verifications
        assertThat(first).singleElement().satisfies(row -> assertThat(row.machine().getMachineId()).isEqualTo("02-first"));
        assertThat(second).singleElement().satisfies(row -> assertThat(row.machine().getMachineId()).isEqualTo("03-second"));
        assertThat(counts.get(profileId)).containsOnlyKeys(FAILED, VERIFIED)
                .containsEntry(FAILED, 2).containsEntry(VERIFIED, 1);
    }

    @Test
    void deviceRows_preserveVisibleRemovalStatusWithoutAnActionableProfile() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profileId = profile(tenant);
        device(tenant, profileId, "moved", OUTSIDE, 1, FAILED);

        // execution
        var rows = statuses.deviceRows(tenant, "moved", OUTSIDE);

        // verifications
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(FAILED);
            assertThat(row.exposedProfileId()).isNull();
        });
    }

    private String profile(String tenant) {
        String uuid = "w" + UUID.randomUUID();
        mongo.insert(WindowsMdmProfile.builder().id(uuid).tenantId(tenant).nameKey(uuid).name("Windows policy")
                .organizationIds(List.of(SELECTED)).state(WindowsMdmProfile.State.ACTIVE).build());
        return uuid;
    }

    private void device(String tenant, String profileId, String id, String customer, long host, WindowsProfileStatus status) {
        Machine machine = new Machine();
        machine.setTenantId(tenant);
        machine.setMachineId(id);
        machine.setOrganizationId(customer);
        machine.setStatus(DeviceStatus.MANAGED);
        mongo.insert(machine);
        ToolConnection connection = new ToolConnection();
        connection.setTenantId(tenant);
        connection.setMachineId(id);
        connection.setToolType(ToolType.FLEET_MDM);
        connection.setStatus(ConnectionStatus.CONNECTED);
        connection.setAgentToolId(Long.toString(host));
        mongo.insert(connection);
        status(tenant, profileId, id, host, status);
    }

    private void status(String tenant, String profileId, String machineId, long host, WindowsProfileStatus status) {
        WindowsProfileDeviceStatus row = new WindowsProfileDeviceStatus();
        row.setTenantId(tenant);
        row.setProfileUuid(profileId);
        row.setProfileName("Windows policy");
        row.setMachineId(machineId);
        row.setFleetHostId(host);
        row.setStatus(status);
        mongo.insert(row);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(WindowsProfileStatusReadRepository.class)
    static class TestApplication {
    }
}
