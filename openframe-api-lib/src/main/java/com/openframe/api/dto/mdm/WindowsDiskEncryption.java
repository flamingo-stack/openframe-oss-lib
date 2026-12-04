package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WindowsDiskEncryption {
    private List<String> organizationIds;
    private List<DiskEncryptionOrganization> organizations;
    private Integer encrypted;
    private Integer encrypting;
    private Integer verifying;
    private Integer pending;
    private Integer failed;
    private Instant updatedAt;
    private String updatedBy;
}
