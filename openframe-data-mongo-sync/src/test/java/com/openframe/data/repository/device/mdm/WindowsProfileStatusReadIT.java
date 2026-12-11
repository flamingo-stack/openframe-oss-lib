package com.openframe.data.repository.device.mdm;

import com.mongodb.client.MongoClient;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.ProfilePage;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.ProfilePageQuery;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.PendingFleetLink;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;
import java.util.UUID;

import static java.util.Locale.ROOT;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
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

    @AfterAll
    static void clean(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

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

    @Test
    void findStatusesReadyToLink_appliesTenantAndConnectionBeforeBatchLimit() {
        String tenant = UUID.randomUUID().toString();
        String anotherTenant = UUID.randomUUID().toString();
        String profileId = profile(tenant);
        status(tenant, profileId, null, 1, VERIFIED);
        status(anotherTenant, profileId, null, 2, FAILED);
        String linked = status(tenant, profileId, null, 2, FAILED);
        connection(anotherTenant, "tenant-without-link", 1);

        assertThat(statuses.findStatusesReadyToLink(tenant, 1)).isEmpty();

        connection(tenant, "newly-linked", 2);

        assertThat(statuses.findStatusesReadyToLink(tenant, 1))
                .containsExactly(new PendingFleetLink(linked, "newly-linked", 2));
        assertThat(statuses.findStatusesReadyToLink(anotherTenant, 1)).isEmpty();
    }

    @Test
    void profileList_filtersBeforePagingByCustomersAndAnyProfileDeviceStatus() {
        String tenant = UUID.randomUUID().toString();
        String foreignTenant = UUID.randomUUID().toString();
        String otherCustomer = "other-customer";
        String excluded = profile(tenant, "A [USB]", List.of(SELECTED));
        String first = profile(tenant, "B [USB]", List.of(SELECTED, otherCustomer));
        String second = profile(tenant, "C [USB]", List.of(SELECTED));
        String wrongCustomer = profile(tenant, "D [USB]", List.of(otherCustomer));
        String wrongName = profile(tenant, "E USB", List.of(SELECTED));
        String foreign = profile(foreignTenant, "F [USB]", List.of(SELECTED));
        device(tenant, excluded, "stale-customer", OUTSIDE, 1, FAILED);
        device(tenant, first, "first", otherCustomer, 2, FAILED);
        device(tenant, second, "second", SELECTED, 3, VERIFIED);
        device(tenant, wrongCustomer, "wrong-customer", otherCustomer, 4, FAILED);
        device(tenant, wrongName, "wrong-name", SELECTED, 5, FAILED);
        device(foreignTenant, foreign, "foreign", SELECTED, 6, FAILED);

        List<WindowsProfileStatus> matching = List.of(FAILED, VERIFIED);
        ProfilePage start = statuses.pageProfiles(tenant,
                new ProfilePageQuery("[usb]", List.of(SELECTED), matching, null, 1, false));
        ProfilePage next = statuses.pageProfiles(tenant,
                new ProfilePageQuery("[usb]", List.of(SELECTED), matching, "b [usb]", 1, false));
        ProfilePage previous = statuses.pageProfiles(tenant,
                new ProfilePageQuery("[usb]", List.of(SELECTED), matching, "c [usb]", 1, true));

        assertThat(start.filteredCount()).isEqualTo(2);
        assertThat(next.filteredCount()).isEqualTo(2);
        assertThat(start.profiles()).singleElement().satisfies(row -> {
            assertThat(row.profile().getId()).isEqualTo(first);
            assertThat(row.counts()).containsOnlyKeys(FAILED).containsEntry(FAILED, 1);
        });
        assertThat(next.profiles()).extracting(row -> row.profile().getId()).containsExactly(second);
        assertThat(previous.profiles()).extracting(row -> row.profile().getId()).containsExactly(first);
        assertThat(statuses.pageProfiles(tenant,
                new ProfilePageQuery("[usb]", List.of(SELECTED), List.of(PENDING), null, 1, false)).filteredCount()).isZero();
    }

    private String profile(String tenant) {
        return profile(tenant, "Windows policy", List.of(SELECTED));
    }

    private String profile(String tenant, String name, List<String> customers) {
        String uuid = "w" + UUID.randomUUID();
        mongo.insert(WindowsMdmProfile.builder().id(uuid).tenantId(tenant)
                .nameKey(name.toLowerCase(ROOT)).name(name)
                .organizationIds(customers).state(WindowsMdmProfile.State.ACTIVE).build());
        return uuid;
    }

    private void device(String tenant, String profileId, String id, String customer, long host, WindowsProfileStatus status) {
        Machine machine = new Machine();
        machine.setTenantId(tenant);
        machine.setMachineId(id);
        machine.setOrganizationId(customer);
        machine.setStatus(DeviceStatus.MANAGED);
        mongo.insert(machine);
        connection(tenant, id, host);
        status(tenant, profileId, id, host, status);
    }

    private void connection(String tenant, String id, long host) {
        ToolConnection connection = new ToolConnection();
        connection.setTenantId(tenant);
        connection.setMachineId(id);
        connection.setToolType(ToolType.FLEET_MDM);
        connection.setStatus(ConnectionStatus.CONNECTED);
        connection.setAgentToolId(Long.toString(host));
        mongo.insert(connection);
    }

    private String status(String tenant, String profileId, String machineId, long host, WindowsProfileStatus status) {
        WindowsProfileDeviceStatus row = new WindowsProfileDeviceStatus();
        row.setTenantId(tenant);
        row.setProfileUuid(profileId);
        row.setProfileName("Windows policy");
        row.setMachineId(machineId);
        row.setFleetHostId(host);
        row.setStatus(status);
        return mongo.insert(row).getId();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(WindowsProfileStatusReadRepository.class)
    static class TestApplication {

        @Bean
        MongoTemplate mongoTemplate(MongoClient client) {
            return new MongoTemplate(client, "mdm_status_read_" + UUID.randomUUID());
        }
    }
}
