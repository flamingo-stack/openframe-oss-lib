package com.openframe.api.service;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.service.OrganizationService;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * For operations that take a customer id and act on it without reading it first (installer links, files and
 * downloads): a customer outside the caller's scope answers "not found", as any scoped read does (design doc #55,
 * section 5). A caller who is not limited is not checked, so nothing changes for them.
 */
@Component
@RequiredArgsConstructor
public class CustomerScopeGuard {

    private final OrganizationService organizationService;

    /**
     * Refuses when {@code organizationId} is not a customer the caller can see; the read goes through the customer
     * filter.
     *
     * @throws NotFoundException {@code ORGANIZATION_NOT_FOUND} for a customer outside the caller's scope
     */
    public void requireVisible(String organizationId) {
        if (CallerCustomers.restriction().isEmpty()) {
            return;
        }
        if (organizationService.getOrganizationByOrganizationId(organizationId).isEmpty()) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND,
                    "Organization not found with id: " + organizationId);
        }
    }
}
