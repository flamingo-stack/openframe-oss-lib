package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

// The devices that join and leave a policy. The devices it names neither way keep their place.
@Value
@Builder
public class OsUpdatePolicyDeviceChange {

    // Null = none.
    List<String> addMachineIds;
    // Null = none. Each must be a device the policy names.
    List<String> removeMachineIds;
}
