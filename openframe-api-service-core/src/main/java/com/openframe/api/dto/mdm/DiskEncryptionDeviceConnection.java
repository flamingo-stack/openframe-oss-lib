package com.openframe.api.dto.mdm;

import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.shared.PageInfo;
import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class DiskEncryptionDeviceConnection {
    List<GenericEdge<DiskEncryptionDeviceStatus>> edges;
    PageInfo pageInfo;
    int filteredCount;
}
