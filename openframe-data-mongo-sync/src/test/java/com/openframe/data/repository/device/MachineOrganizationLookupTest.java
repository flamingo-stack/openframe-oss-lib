package com.openframe.data.repository.device;

import com.openframe.data.document.device.Machine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MachineOrganizationLookupTest {

    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);

    @Test
    @DisplayName("currentOrganizations: one query on the tenant's devices, reading only machineId and organizationId")
    void currentOrganizations_oneProjectedQueryOfTheTenant() {
        when(mongoTemplate.find(any(Query.class), eq(Machine.class))).thenReturn(List.of(machine("m-1", "org-a")));

        Map<String, String> found = MachineOrganizationLookup.currentOrganizations(mongoTemplate, "t-1",
                Arrays.asList("m-1", "m-1", null, "m-2"));

        assertThat(found).containsExactly(Map.entry("m-1", "org-a"));
        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(query.capture(), eq(Machine.class));
        assertThat(query.getValue().getQueryObject().toJson())
                .contains("\"tenantId\": \"t-1\"").contains("\"m-1\", \"m-2\"");
        assertThat(query.getValue().getFieldsObject().keySet()).containsExactlyInAnyOrder("machineId", "organizationId");
    }

    @Test
    @DisplayName("currentOrganizations: no devices, no query")
    void currentOrganizations_noDevices_noQuery() {
        assertThat(MachineOrganizationLookup.currentOrganizations(mongoTemplate, "t-1", List.of())).isEmpty();
        assertThat(MachineOrganizationLookup.currentOrganizations(mongoTemplate, "t-1", null)).isEmpty();
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    @DisplayName("distinctOrganizations: each customer once, sorted; a device without a known customer adds nothing")
    void distinctOrganizations_distinctSortedKnownOnly() {
        Map<String, String> byMachine = Map.of("m-1", "org-b", "m-2", "org-a", "m-3", "org-b");

        assertThat(MachineOrganizationLookup.distinctOrganizations(byMachine, List.of("m-1", "m-2", "m-3", "m-unknown")))
                .containsExactly("org-a", "org-b");
        assertThat(MachineOrganizationLookup.distinctOrganizations(byMachine, null)).isEmpty();
    }

    private static Machine machine(String machineId, String organizationId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setOrganizationId(organizationId);
        return machine;
    }
}
