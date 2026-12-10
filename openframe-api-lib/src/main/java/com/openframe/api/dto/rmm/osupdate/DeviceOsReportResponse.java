package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

// The OS tab of one device in one answer.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceOsReportResponse {

    private DeviceOsStateResponse osState;
    // null = no end of support is known for the device.
    private LocalDate endOfSupportAt;
    private Boolean supportEnded;
    private List<DeviceOsUpdateResponse> updates;
}
