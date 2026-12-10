package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDate;
import java.util.List;

// The OS tab of one device in one answer.
@Value
@Builder
public class DeviceOsReportResponse {

    DeviceOsStateResponse osState;
    // null = no end of support is known for the device.
    LocalDate endOfSupportAt;
    Boolean supportEnded;
    List<DeviceOsUpdateResponse> updates;
}
