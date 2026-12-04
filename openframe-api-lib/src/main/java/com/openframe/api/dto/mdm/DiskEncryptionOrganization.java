package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiskEncryptionOrganization {
    private String organizationId;
    private boolean required;
    private Integer devicesInMdm;
    private Integer encryptedDevices;
}
