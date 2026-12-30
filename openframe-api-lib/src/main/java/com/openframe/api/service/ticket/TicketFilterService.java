package com.openframe.api.service.ticket;

import com.openframe.security.access.SecurityContextExecutors;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.TicketFilterOption;
import com.openframe.api.dto.ticket.TicketFilters;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.HasAccess;
import com.openframe.security.access.Permissions;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.stream.Stream;
import java.util.concurrent.CompletableFuture;

import static com.openframe.api.util.AuthPrincipalUtils.validateAdminAccess;

/**
 * Filter options for the ticket list. Tag option values are raw tag ids; GraphQL callers encode
 * them into Relay global ids themselves.
 *
 * <p>The assignee options name every colleague, so in enforce they are listed only for a caller with View on Users
 * and roles; anyone else gets only themself, which is all "Me" needs (design doc #55, decision of 29 Dec). Outside
 * enforce the request carries no resolved access (a legacy token, or no authentication at all on the External API),
 * so the list is as before roles.
 *
 * <p>Builds its own {@link AccessCheck} rather than injecting one, as {@code ToolProxyAccess} does: the bean is defined
 * only where the access configuration is imported, which on the External API is enforce alone.
 */
@Service
@Slf4j
@Validated
@RequiredArgsConstructor
public class TicketFilterService {

    private final TicketTagService ticketTagService;
    private final OrganizationRepository organizationRepository;
    private final UserRepository userRepository;
    private final TicketStatusService ticketStatusService;
    private final AccessCheck accessCheck = new AccessCheck(AccessRoleHierarchy.create());

    /** The filter options for {@code principal}; the assignee options follow the rule in the class comment. */
    public CompletableFuture<TicketFilters> getFilters(AuthPrincipal principal, TicketFilterInput filter) {
        validateAdminAccess(principal);
        log.debug("Fetching ticket filters with current filter: {}", filter);
        // Decided here, on the request thread, so the async lookup does not depend on the context being carried.
        boolean seesPeople = seesPeople(SecurityContextHolder.getContext().getAuthentication());

        CompletableFuture<List<TicketFilterOption>> statusFuture =
                CompletableFuture.supplyAsync(this::getStatusOptions, SecurityContextExecutors.commonPool());
        CompletableFuture<List<TicketFilterOption>> orgFuture =
                CompletableFuture.supplyAsync(this::getOrganizationOptions, SecurityContextExecutors.commonPool());
        CompletableFuture<List<TicketFilterOption>> assigneeFuture =
                CompletableFuture.supplyAsync(() -> getAssigneeOptions(seesPeople, principal),
                        SecurityContextExecutors.commonPool());
        CompletableFuture<List<TicketFilterOption>> tagFuture =
                CompletableFuture.supplyAsync(this::getTagOptions, SecurityContextExecutors.commonPool());

        return CompletableFuture.allOf(statusFuture, orgFuture, assigneeFuture, tagFuture)
                .thenApply(v -> TicketFilters.builder()
                        .statuses(statusFuture.join())
                        .organizationIds(orgFuture.join())
                        .assigneeIds(assigneeFuture.join())
                        .tagIds(tagFuture.join())
                        .build());
    }

    private List<TicketFilterOption> getStatusOptions() {
        return ticketStatusService.list().stream()
                .map(status -> TicketFilterOption.builder()
                        .value(status.getId())
                        .label(status.getName())
                        .build())
                .toList();
    }

    private List<TicketFilterOption> getOrganizationOptions() {
        return organizationRepository.findAll().stream()
                .map(org -> TicketFilterOption.builder()
                        .value(org.getOrganizationId())
                        .label(org.getName())
                        .build())
                .toList();
    }

    private List<TicketFilterOption> getAssigneeOptions(boolean seesPeople, AuthPrincipal caller) {
        return assignees(seesPeople, caller)
                .map(user -> TicketFilterOption.builder()
                        .value(user.getId())
                        .label(TicketUserNames.displayName(user))
                        .build())
                .toList();
    }

    /** Whether {@code authentication} may see every colleague: no resolved access (before roles), or Users and roles View. */
    private boolean seesPeople(Authentication authentication) {
        return !(authentication instanceof HasAccess)
                || accessCheck.has(authentication, Permissions.USERS_AND_ROLES_VIEW);
    }

    private Stream<User> assignees(boolean seesPeople, AuthPrincipal caller) {
        if (seesPeople) {
            return userRepository.findAll().stream();
        }
        if (isUnidentified(caller)) {
            return Stream.empty();
        }
        return userRepository.findByTenantIdAndId(caller.getTenantId(), caller.getId()).stream();
    }

    /** Whether {@code caller} lacks the user id or tenant its own record is looked up by. */
    private static boolean isUnidentified(AuthPrincipal caller) {
        return !StringUtils.hasText(caller.getId()) || !StringUtils.hasText(caller.getTenantId());
    }

    private List<TicketFilterOption> getTagOptions() {
        return ticketTagService.getTags().stream()
                .map(tag -> TicketFilterOption.builder()
                        .value(tag.getId())
                        .label(tag.getKey())
                        .build())
                .toList();
    }
}
