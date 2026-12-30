package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// The devices "Turn On for All" adds to one policy. One of osUpdatePolicy and newPolicy is set.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyTurnOnTargetResponse {

    // The stored policy the devices join. Null = they join newPolicy.
    private OsUpdatePolicyResponse osUpdatePolicy;

    // The policy that would be made with the defaults: no id and no dates. Null = they join osUpdatePolicy.
    private OsUpdatePolicyResponse newPolicy;

    private int addedDeviceCount;

    // The devices of addedDeviceCount.
    private List<String> addedMachineIds;
}
