package com.openframe.api.service.installer;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class InstallerOrganizations {

    private final OrganizationService organizationService;

    public void requireExisting(String organizationId) {
        if (!exists(organizationId)) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found");
        }
    }

    public boolean exists(String organizationId) {
        return organizationService.getOrganizationByOrganizationId(organizationId).isPresent();
    }
}
