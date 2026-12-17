package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.util.List;

// One update across a tenant's devices, each device by its latest install of it, as the database groups it.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateStabilityCounts {

    @Id
    private String identifier;
    private int deviceCount;
    // Not rated yet, their window still open.
    private int collectingDeviceCount;
    private int blueScreenDeviceCount;
    // One per device; null = not rated.
    private List<Double> scores;
    // One per device: the blue screens its usual rate gives over its window after the install.
    private List<Double> expectedBlueScreens;
}
