package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// The devices that join and leave a policy. The devices it names neither way keep their place.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyDeviceChange {

    // Null = none.
    private List<String> addMachineIds;
    // Null = none. Each must be a device the policy names.
    private List<String> removeMachineIds;
}
