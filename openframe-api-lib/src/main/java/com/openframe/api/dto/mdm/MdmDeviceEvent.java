package com.openframe.api.dto.mdm;

import com.openframe.data.document.mdm.MdmDeviceEventType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MdmDeviceEvent {

    private String id;
    private MdmDeviceEventType type;
    private Instant at;
    private String by;
    private String detail;
}
