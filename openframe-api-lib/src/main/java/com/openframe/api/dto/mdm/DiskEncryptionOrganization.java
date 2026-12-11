package com.openframe.api.dto.mdm;

import com.openframe.data.document.organization.Organization;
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
    private Organization organization;
    private boolean required;
}
