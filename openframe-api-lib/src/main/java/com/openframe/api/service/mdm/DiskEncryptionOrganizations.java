package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.organization.OrganizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static java.util.function.Predicate.not;

@Component
@RequiredArgsConstructor
public class DiskEncryptionOrganizations {

    private static final Comparator<Organization> BY_NAME = Comparator.comparing(Organization::getName,
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));

    private final OrganizationRepository organizationRepository;

    public List<DiskEncryptionOrganization> list(Collection<String> requiredOrganizationIds) {
        Set<String> required = Set.copyOf(requiredOrganizationIds);
        return organizationRepository.findAll().stream()
                .filter(Organization::isActive)
                .sorted(BY_NAME)
                .map(organization -> DiskEncryptionOrganization.builder()
                        .organizationId(organization.getOrganizationId())
                        .required(required.contains(organization.getOrganizationId()))
                        .build())
                .toList();
    }

    public Set<String> required(List<String> requestedIds, List<String> savedIds) {
        Set<String> requested = new LinkedHashSet<>(requestedIds);
        Set<String> saved = new LinkedHashSet<>(savedIds);
        Set<String> lookedUp = new LinkedHashSet<>(requested);
        lookedUp.addAll(saved);
        if (lookedUp.isEmpty()) {
            return requested;
        }
        Map<String, Organization> organizations = organizationsById(lookedUp);
        List<String> refused = requested.stream()
                .filter(id -> !saved.contains(id) && !has(organizations, id, Organization::isActive))
                .toList();
        if (!refused.isEmpty()) {
            throw new BadRequestException("Not an active organization of the workspace: " + String.join(", ", refused));
        }
        Set<String> required = new LinkedHashSet<>();
        requested.stream().filter(id -> has(organizations, id, not(Organization::isDeleted))).forEach(required::add);
        saved.stream().filter(id -> has(organizations, id, Organization::isArchived)).forEach(required::add);
        return required;
    }

    public List<String> notDeleted(List<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        Map<String, Organization> organizations = organizationsById(new LinkedHashSet<>(organizationIds));
        return organizationIds.stream().filter(id -> has(organizations, id, not(Organization::isDeleted))).toList();
    }

    private Map<String, Organization> organizationsById(Set<String> organizationIds) {
        return organizationRepository.findByOrganizationIdIn(organizationIds).stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, organization -> organization,
                        (first, second) -> first));
    }

    private static boolean has(Map<String, Organization> organizations, String organizationId,
                               Predicate<Organization> state) {
        Organization organization = organizations.get(organizationId);
        return organization != null && state.test(organization);
    }
}
