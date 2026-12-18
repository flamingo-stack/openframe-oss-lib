package com.openframe.api.service.installer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.ToString;

@Getter
@Builder
@AllArgsConstructor
@ToString
public class NewInstallerLink {

    private final String organizationId;
    private final String userId;
    private final String mspName;
    @ToString.Exclude
    private final String token;
    private final String recipient;

    public boolean isEmailed() {
        return recipient != null;
    }
}
