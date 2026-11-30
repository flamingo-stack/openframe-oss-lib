package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
@Builder
public class OsUpdatePolicyResponse {
    private String id;
    private String name;
    private List<String> machineIds;
    private Instant createdAt;
    private Instant updatedAt;
}
