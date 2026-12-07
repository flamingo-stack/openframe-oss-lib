package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.Builder;
import lombok.Value;

import java.util.List;

// The devices "Turn On for All" adds to one policy.
@Value
@Builder
public class OsUpdatePolicyTurnOnTarget {

    // No id = a policy made with the defaults, not stored yet: it names only addedMachineIds.
    OsUpdatePolicy osUpdatePolicy;

    List<String> addedMachineIds;
}
