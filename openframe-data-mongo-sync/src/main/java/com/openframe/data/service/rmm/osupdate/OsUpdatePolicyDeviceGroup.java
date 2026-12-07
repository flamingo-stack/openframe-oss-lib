package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.Builder;
import lombok.Value;

// The devices of one organization and one product type that a policy names.
@Value
@Builder
public class OsUpdatePolicyDeviceGroup {

    OsUpdatePolicy osUpdatePolicy;

    // Null = the devices are in no organization.
    String organizationId;

    OsProductType osProductType;

    long deviceCount;
}
