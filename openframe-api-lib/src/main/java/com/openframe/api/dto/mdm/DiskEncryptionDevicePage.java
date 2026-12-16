package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiskEncryptionDevicePage {
    private List<Entry> entries;
    private boolean hasNextPage;
    private boolean hasPreviousPage;
    private int filteredCount;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Entry {
        private DiskEncryptionDeviceStatus device;
        private String cursor;
    }
}
