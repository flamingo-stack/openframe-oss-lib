package com.openframe.api.dto.rmm.osupdate;

import com.openframe.api.dto.device.DeviceFilterCriteria;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyAllAssignableDevicesInput {

    // WARNING: GraphQL binds DeviceFilterInput to this type field by field, with no GraphQLDeviceMapper in
    // between. Null = no filter.
    private DeviceFilterCriteria filter;
    private String search;
}
