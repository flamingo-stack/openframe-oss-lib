package com.openframe.data.document.device.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Stores a workspace's incident rule for new Windows profiles. */
@Getter
@AllArgsConstructor
@Document("windows_mdm_profile_failure_policies")
public class WindowsMdmProfileFailurePolicy implements TenantScoped {

    @Id
    private final String id;
    @Setter
    private String tenantId;
    private final MdmProfileIncidentRule rule;
}
