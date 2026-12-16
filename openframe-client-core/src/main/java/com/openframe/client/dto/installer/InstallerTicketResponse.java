package com.openframe.client.dto.installer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InstallerTicketResponse {

    @ToString.Exclude
    private String ticket;
    private String organizationId;
    private String userId;
    private String mspName;
}
