package com.openframe.api.dto.mdm;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class DiskEncryptionDevicePage {
    List<Entry> entries;
    boolean hasNextPage;
    boolean hasPreviousPage;
    int filteredCount;

    @Value
    public static class Entry {
        DiskEncryptionDeviceStatus device;
        String cursor;
    }
}
