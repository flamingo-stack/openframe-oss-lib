package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyResponseMapperTest {

    private static final Instant CREATED_AT = Instant.parse("2026-10-20T12:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-21T08:30:00Z");

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper = new OsUpdatePolicyResponseMapper();

    @Test
    void toResponse_policy_itsIdNameDevicesAndDates() {
        // setup
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .id("policy-1")
                .name("Servers")
                .machineIds(List.of("machine-1", "machine-2"))
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();

        // execution
        OsUpdatePolicyResponse response = osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy);

        // verifications
        assertThat(response.getId()).isEqualTo("policy-1");
        assertThat(response.getName()).isEqualTo("Servers");
        assertThat(response.getMachineIds()).containsExactly("machine-1", "machine-2");
        assertThat(response.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(response.getUpdatedAt()).isEqualTo(UPDATED_AT);
    }
}
