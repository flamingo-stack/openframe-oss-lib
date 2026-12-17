package com.openframe.api.service.user;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.user.FilterOption;
import com.openframe.api.dto.user.UpdateUserRequest;
import com.openframe.api.dto.user.UserFilterInput;
import com.openframe.api.dto.user.UserFilters;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.dto.user.UserPageResponse;
import com.openframe.api.exception.OperationNotAllowedException;
import com.openframe.api.exception.OwnerDeleteNotAllowedException;
import com.openframe.api.exception.UserNotFoundException;
import com.openframe.api.mapper.UserMapper;
import com.openframe.api.service.access.AccessChangeEffects;
import com.openframe.api.service.processor.UserProcessor;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.Audited;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.auth.SsoIdentityRepository;
import com.openframe.data.repository.user.UserListFilter;
import com.openframe.data.repository.user.UserPageCursor;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.notification.mail.service.EmailService;
import com.openframe.security.access.BuiltInRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.USER_DELETE;
import static com.openframe.data.document.audit.AuditAction.USER_OWNERSHIP_TRANSFER;
import static com.openframe.data.document.audit.AuditAction.USER_OWN_ACCOUNT_DELETE;
import static com.openframe.data.document.audit.AuditAction.USER_UPDATE;
import static com.openframe.data.document.user.UserRole.OWNER;
import static com.openframe.data.document.user.UserRole.grantedFor;
import static com.openframe.data.document.user.UserStatus.ACTIVE;
import static com.openframe.data.document.user.UserStatus.DELETED;
import static com.openframe.data.document.user.UserStatus.SELF_DELETED;

@Service
@Slf4j
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final SsoIdentityRepository ssoIdentityRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final UserMapper userMapper;
    private final UserProcessor userProcessor;
    private final EmailService emailService;
    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;
    private final TenantRepository tenantRepository;
    private final AccessChangeEffects accessChangeEffects;

    public Optional<User> getUserByEmail(String email) {
        return userRepository.findByEmail(email);
    }

    public boolean existsActiveUserByEmail(String email) {
        return userRepository.existsByEmailAndStatus(email, UserStatus.ACTIVE);
    }

    /** Upper bound for a REST page; lower it once no client asks for the whole tenant in one page. */
    static final int MAX_REST_PAGE_SIZE = 1000;

    /** The order of the GraphQL connection, so a REST page and a GraphQL page agree. */
    static final Sort USER_ORDER = Sort.by(Sort.Order.asc("email"), Sort.Order.asc("_id"));

    public UserPageResponse listUsers(int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_REST_PAGE_SIZE), USER_ORDER);
        Page<User> p = userRepository.findAll(pageable);
        UserPageResponse response = UserPageResponse.builder()
                .items(p.getContent().stream().map(userMapper::toResponse).toList())
                .page(p.getNumber())
                .size(p.getSize())
                .totalElements(p.getTotalElements())
                .totalPages(p.getTotalPages())
                .hasNext(p.hasNext())
                .build();
        userProcessor.postProcessUserGet(response);
        return response;
    }

    public CountedGenericQueryResult<UserResponse> queryUsers(UserFilterInput filter, String search,
                                                             CursorPaginationCriteria pagination) {
        CursorPaginationCriteria page = pagination.normalize();
        UserListFilter listFilter = toListFilter(filter, search);
        long filteredCount = userRepository.countUsers(listFilter);
        List<User> fetched = userRepository.findUsersPage(
                listFilter, page.getCursor(), page.isBackward(), page.getLimit() + 1);
        CursorPage<User> cursorPage = CursorPage.assemble(fetched, page);
        List<UserResponse> items = toResponses(cursorPage.items());
        return CountedGenericQueryResult.<UserResponse>builder()
                .items(items)
                .pageInfo(PageInfo.builder()
                        .hasNextPage(cursorPage.hasNextPage())
                        .hasPreviousPage(cursorPage.hasPreviousPage())
                        .startCursor(items.isEmpty() ? null : cursorOf(items.getFirst()))
                        .endCursor(items.isEmpty() ? null : cursorOf(items.getLast()))
                        .build())
                .filteredCount((int) filteredCount)
                .build();
    }

    /**
     * Counts each status and role under the search, the exclusions and the other funnel's ticks, but not its own
     * funnel's, so ticking within a funnel keeps all of it on offer. Zero counts included.
     */
    public UserFilters userFilters(UserFilterInput filter, String search) {
        UserListFilter listFilter = toListFilter(filter, search);
        return new UserFilters(
                Arrays.stream(UserStatus.values())
                        .map(status -> new FilterOption<>(status,
                                (int) userRepository.countUsers(listFilter.withStatuses(List.of(status)))))
                        .toList(),
                Arrays.stream(UserRole.values())
                        .map(role -> new FilterOption<>(role,
                                (int) userRepository.countUsers(listFilter.withRoles(grantedFor(List.of(role))))))
                        .toList());
    }

    private static UserListFilter toListFilter(UserFilterInput filter, String search) {
        return filter == null
                ? new UserListFilter(null, null, null, search)
                : new UserListFilter(filter.getStatuses(), grantedFor(filter.getRoles()), filter.getExcludeIds(),
                        search);
    }

    public Optional<UserResponse> findUserById(String id) {
        return userRepository.findById(id).map(user -> toResponses(List.of(user)).getFirst());
    }

    private static String cursorOf(UserResponse user) {
        return CursorCodec.encode(UserPageCursor.of(user.getEmail(), user.getId()));
    }

    public UserResponse getUserById(String id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException(id));
        UserResponse response = userMapper.toResponse(user);
        userProcessor.postProcessUserGet(response);
        return response;
    }

    public List<UserResponse> getUsersByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return toResponses(userRepository.findAllById(ids));
    }

    /** Maps through the {@link UserProcessor}, which adds the avatar in SaaS. */
    private List<UserResponse> toResponses(List<User> users) {
        UserPageResponse pageResponse = UserPageResponse.builder()
                .items(users.stream().map(userMapper::toResponse).toList())
                .build();
        userProcessor.postProcessUserGet(pageResponse);
        return pageResponse.getItems();
    }

    @Audited(action = USER_UPDATE, targetId = "#id",
            details = {"firstName=#result == null ? #request.firstName : null",
                    "lastName=#result == null ? #request.lastName : null"})
    public UserResponse updateUser(String id, UpdateUserRequest request) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException(id));
        if (user.getStatus() != ACTIVE) {
            // A self-deleted account is anonymized: naming it again would undo that.
            throw new OperationNotAllowedException("Only an active user can be edited");
        }

        if (request.getFirstName() != null) {
            user.setFirstName(request.getFirstName());
        }
        if (request.getLastName() != null) {
            user.setLastName(request.getLastName());
        }

        User savedUser = userRepository.save(user);
        userProcessor.postProcessUserUpdated(savedUser);
        return toResponses(List.of(savedUser)).getFirst();
    }

    @Audited(action = USER_DELETE, targetId = "#id")
    public void deleteUser(String id) {
        User user = requireDeletable(id);
        if (user.getStatus() != ACTIVE) {
            return;
        }
        user.setStatus(DELETED);
        completeDeletion(user, user.getEmail());
    }

    public void deleteOwnAccount(String id) {
        AuditCall auditCall = AuditCall.of(USER_OWN_ACCOUNT_DELETE, id)
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals)
                .withDetailsFromResult(deleted -> Boolean.TRUE.equals(deleted)
                        ? Map.of("status", SELF_DELETED.name()) : Map.of());
        AuditActor actorWithoutNameAndEmail = auditRecorder.context().actor().withName(null).withEmail(null);
        AuditContext context = auditRecorder.context(actorWithoutNameAndEmail);
        auditRecorder.runInContext(context, () -> auditedMethodRunner.run(auditCall, () -> anonymizeAndDelete(id)));
    }

    private boolean anonymizeAndDelete(String id) {
        User user = requireDeletable(id);
        if (user.getStatus() != ACTIVE) {
            return false;
        }
        // Self-deletion anonymizes the email, so capture the real address for the notification
        String originalEmail = user.getEmail();
        user.setStatus(SELF_DELETED);
        anonymize(user);
        completeDeletion(user, originalEmail);
        return true;
    }

    private User requireDeletable(String id) {
        User user = userRepository.findById(id).orElseThrow(() -> new UserNotFoundException(id));
        if (user.getRoles().contains(OWNER)) {
            throw new OwnerDeleteNotAllowedException("Owner accounts can’t be deleted; transfer ownership first");
        }
        return user;
    }

    private void completeDeletion(User user, String emailToNotify) {
        User savedUser = userRepository.save(user);

        // A deleted user's API keys must stop working, and stay off if the account is restored.
        long disabledKeys = apiKeyRepository.disableAllByTenantIdAndUserId(
                savedUser.getTenantId(), savedUser.getId(), Instant.now());
        if (disabledKeys > 0) {
            log.info("Disabled {} API key(s) of deleted user {}", disabledKeys, savedUser.getId());
        }

        // A deleted user's federated identity links must not keep resolving future SSO logins
        // to this account. Best-effort — the deletion itself is already committed.
        try {
            ssoIdentityRepository.deleteByUserId(savedUser.getId());
        } catch (Exception e) {
            log.warn("Failed to remove sso identity links for deleted user {}: {}", savedUser.getId(), e.getMessage());
        }

        userProcessor.postProcessUserDeleted(savedUser);

        // Notification failure must not fail the already-completed deletion
        try {
            emailService.sendAccountDeletedEmail(emailToNotify);
        } catch (Exception e) {
            log.error("Failed to send account deletion email to {}", emailToNotify, e);
        }
    }

    /**
     * Transfer the OWNER role from the requester to another active user in the tenant.
     * Only the current owner can transfer ownership. The new owner is granted first, the tenant's
     * ownerId moved next and the requester demoted last, so a failure in between leaves two owners
     * (recoverable by a second transfer) rather than none.
     */
    @Audited(action = USER_OWNERSHIP_TRANSFER, targetId = "#newOwnerId")
    public void transferOwnership(String newOwnerId, String requesterUserId) {
        User requester = userRepository.findById(requesterUserId)
                .orElseThrow(() -> new UserNotFoundException(requesterUserId));

        if (!requester.getRoles().contains(OWNER)) {
            throw new OperationNotAllowedException("Only the owner can transfer ownership");
        }
        if (newOwnerId.equals(requesterUserId)) {
            return;
        }

        User newOwner = userRepository.findById(newOwnerId)
                .filter(candidate -> Objects.equals(candidate.getTenantId(), requester.getTenantId()))
                .orElseThrow(() -> new UserNotFoundException(newOwnerId));
        if (newOwner.getStatus() != ACTIVE) {
            throw new OperationNotAllowedException("Ownership can only be transferred to an active user");
        }

        accessChangeEffects.assign(newOwner, ownerAssignment(BuiltInRole.OWNER));
        User savedNewOwner = userRepository.save(newOwner);
        userProcessor.postProcessUserUpdated(savedNewOwner);
        accessChangeEffects.saved(savedNewOwner);
        pointTenantOwnerAt(requester.getTenantId(), savedNewOwner);

        List<String> requesterRoles = roleNames(requester.getRoles());
        accessChangeEffects.assign(requester, ownerAssignment(BuiltInRole.ADMIN));
        User savedRequester = userRepository.save(requester);
        userProcessor.postProcessUserUpdated(savedRequester);
        accessChangeEffects.saved(savedRequester);
        auditRecorder.record(AuditEntry.builder()
                .action(USER_OWNERSHIP_TRANSFER)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(savedRequester.getId())
                .changes(Map.of("roles", new AuditChange(requesterRoles, roleNames(savedRequester.getRoles()))))
                .build());

        // Notification failure must not fail the already-completed transfer
        try {
            emailService.sendOwnershipTransferEmail(savedNewOwner.getEmail());
        } catch (Exception e) {
            log.error("Failed to send ownership transfer email to {}", savedNewOwner.getEmail(), e);
        }
    }

    /**
     * Owner or Admin with every customer, stored with the role: a person's assignment wins over their legacy
     * roles, so an assignment left from before the transfer must not outlive it.
     */
    private static AccessAssignment ownerAssignment(BuiltInRole role) {
        return AccessAssignment.builder().roleId(role.getId()).scope(ScopeAssignment.allCustomers()).build();
    }

    /** Points the requester's tenant's ownerId at the new Owner. */
    private void pointTenantOwnerAt(String tenantId, User newOwner) {
        long updated = tenantRepository.updateOwnerId(tenantId, newOwner.getId(), LocalDateTime.now());
        if (updated == 0) {
            log.warn("Tenant {} not found while moving its ownerId to user {}", tenantId, newOwner.getId());
        }
    }

    /**
     * Erase personal data on self-deletion. The email tombstone must stay unique per user
     * because of the unique {tenantId, email} index on the users collection, and freeing the
     * real email lets the person register a fresh account later instead of reactivating this
     * one. The document is an AuthUser at runtime (polymorphic {@code _class} mapping), so
     * credential fields are cleared too.
     */
    private void anonymize(User user) {
        user.setEmail("deleted-" + user.getId() + "@deleted.invalid");
        user.setFirstName("Deleted");
        user.setLastName("Account");
        if (user instanceof AuthUser authUser) {
            authUser.setPasswordHash(null);
            authUser.setExternalUserId(null);
            authUser.setImageUrl(null);
        }
    }

    private static List<String> roleNames(List<UserRole> roles) {
        return roles.stream().map(UserRole::name).toList();
    }
}


