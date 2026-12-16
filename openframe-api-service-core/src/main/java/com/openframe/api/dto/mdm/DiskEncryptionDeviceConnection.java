package com.openframe.api.dto.mdm;

import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.shared.PageInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiskEncryptionDeviceConnection {
    private List<GenericEdge<DiskEncryptionDeviceStatus>> edges;
    private PageInfo pageInfo;
    private int filteredCount;
}
