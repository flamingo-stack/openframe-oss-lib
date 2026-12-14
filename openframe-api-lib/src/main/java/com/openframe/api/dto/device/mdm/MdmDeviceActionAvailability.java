package com.openframe.api.dto.device.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MdmDeviceActionAvailability {
    private MdmDeviceAction action;
    private boolean available;
    private MdmActionUnavailableReason unavailableReason;
}
