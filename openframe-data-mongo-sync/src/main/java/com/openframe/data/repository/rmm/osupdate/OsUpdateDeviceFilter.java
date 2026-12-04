package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder(toBuilder = true)
public class OsUpdateDeviceFilter {

    public static final OsUpdateDeviceFilter NONE = OsUpdateDeviceFilter.builder().build();

    // Null or empty = every status.
    List<OsUpdateOnDeviceStatus> statuses;

    // Null or empty = every organization.
    List<String> organizationIds;
}
