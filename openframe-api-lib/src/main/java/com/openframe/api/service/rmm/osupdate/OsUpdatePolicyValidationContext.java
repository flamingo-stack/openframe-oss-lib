package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.Builder;
import lombok.Value;

import java.util.Collection;

@Value
@Builder(toBuilder = true)
public class OsUpdatePolicyValidationContext {

    OsUpdatePolicyInput osUpdatePolicyInput;
    boolean allAssignableDevicesAsked;

    // A device of another policy leaves it for this one; false = it is refused.
    boolean moveDevices;
    // The devices Add All Devices resolved to: they join machineIds and are not checked again.
    Collection<String> allAssignableMachineIds;
    Collection<OsUpdatePolicy> otherOsUpdatePolicies;
    // The devices of machineIds the stored policy does not name yet.
    Collection<String> addedMachineIds;
    // What the tenant stores for addedMachineIds. A state names the policy of its device, if any.
    Collection<Machine> addedMachines;
    Collection<DeviceOsState> addedDeviceOsStates;
}
