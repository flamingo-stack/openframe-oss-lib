package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateOrganizationDeviceCount {

    // Null = the devices whose row has no organization.
    @Id
    private String organizationId;
    private long deviceCount;
}
