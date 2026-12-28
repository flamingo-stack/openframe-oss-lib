package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class OsUpdatePolicyAssignableDevicesScope {

    // false = only the devices no policy names.
    boolean withDevicesOfOtherPolicies;

    // The policy the devices are chosen for, its own devices are left out. Null = a new policy.
    String osUpdatePolicyId;
}
