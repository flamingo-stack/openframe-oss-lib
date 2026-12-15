package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.util.List;

// One update across a tenant's devices, each device by its latest install of it. Computed by the database.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateStabilitySummary {

    @Id
    private String identifier;
    private String title;
    private DeviceCounts devices;
    // Still collecting: their window is open.
    private int collectingDeviceCount;
    private Double medianScore;
    // Every update installed together with this one on at least one device.
    private List<InstalledTogether> installedTogether;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DeviceCounts {
        private int deviceCount;
        private int ratedDeviceCount;
        private int worseDeviceCount;
        private int blueScreenDeviceCount;
        // How many would have a blue screen in the same time at their usual rate.
        private double expectedBlueScreenDeviceCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InstalledTogether {
        private String identifier;
        // This update's devices that installed the other one in the same batch.
        private DeviceCounts devices;
    }
}
