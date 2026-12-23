package com.openframe.api.service.access;

import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The customers a scope names, for showing it and for checking ids given in an assignment. */
@Service
@RequiredArgsConstructor
public class CustomerScopeService {

    private final OrganizationRepository organizationRepository;

    /** The customers {@code scope} lists, by name; empty for every customer (nothing to list). */
    public List<Organization> customersOf(CustomerScope scope) {
        if (scope.all() || scope.organizationIds().isEmpty()) {
            return List.of();
        }
        return organizationRepository.findByOrganizationIdIn(scope.organizationIds()).stream()
                .sorted(Comparator.comparing(Organization::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * {@code organizationIds} as a scope, when every one is a customer of the tenant.
     *
     * @throws ValidationException naming the ids that are no customer
     */
    public CustomerScope requireCustomers(Set<String> organizationIds) {
        Set<String> unknown = new HashSet<>(organizationIds);
        organizationRepository.findByOrganizationIdIn(organizationIds).stream()
                .map(Organization::getOrganizationId)
                .forEach(unknown::remove);
        if (!unknown.isEmpty()) {
            throw new ValidationException("Unknown customers: " + unknown);
        }
        return CustomerScope.of(organizationIds);
    }
}
