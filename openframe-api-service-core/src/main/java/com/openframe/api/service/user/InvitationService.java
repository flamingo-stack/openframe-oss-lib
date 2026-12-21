package com.openframe.api.service.user;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.invitation.CreateInvitationRequest;
import com.openframe.api.dto.invitation.InvitationFilterInput;
import com.openframe.api.dto.invitation.InvitationFilters;
import com.openframe.api.dto.invitation.InvitationPageResponse;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.Role;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.MutationError;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.user.FilterOption;
import com.openframe.api.mapper.InvitationMapper;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.processor.InvitationProcessor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.util.InvitationAcceptToken;
import com.openframe.core.validation.ValidEmail;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.user.InvitationListFilter;
import com.openframe.data.repository.user.InvitationPageCursor;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.notification.mail.service.EmailService;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.openframe.data.document.audit.AuditAction.INVITATION_CREATE;
import static com.openframe.data.document.audit.AuditAction.INVITATION_RESEND;
import static com.openframe.data.document.audit.AuditAction.INVITATION_REVOKE;
import static com.openframe.data.document.audit.AuditDetailKey.INVITATION_IDS;
import static com.openframe.data.document.user.UserRole.grantedFor;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvitationService {

    private final InvitationRepository invitationRepository;
    private final InvitationMapper invitationMapper;
    private final EmailService emailService;
    private final UserService userService;
    private final InvitationProcessor invitationProcessor;
    private final EmailDomainPolicy emailDomainPolicy;
    private final UserAccessService userAccessService;
    private final AccessSettingsService accessSettingsService;
    private final TenantIdProvider tenantIdProvider;
    private final ApiServiceAudit apiServiceAudit;

    @Audited(action = INVITATION_CREATE, targetId = "#result.id",
            targetName = "#request.email.toLowerCase(T(java.util.Locale).ROOT)")
    public InvitationResponse createInvitation(CreateInvitationRequest request) {
        emailDomainPolicy.ensureEmailAllowed(request.getEmail());

        String email = request.getEmail().toLowerCase(Locale.ROOT);
        if (userService.existsActiveUserByEmail(email)) {
            throw new ConflictException("User with email " + email + " already exists in tenant");
        }

        // The email is the only place the token goes: the response and the list carry the id, which accepts nothing.
        String acceptToken = InvitationAcceptToken.generate();
        String acceptTokenHash = InvitationAcceptToken.hash(acceptToken);
        boolean nothingAsked = request.getAccess() == null && request.getRoles() == null;
        if (nothingAsked && accessSettingsService.appliesDefault()) {
            request.setAccess(accessSettingsService.defaultAssignment().toAssignment());
        }
        Invitation invitation = invitationMapper.toEntity(request);
        invitation.setAcceptTokenHash(acceptTokenHash);
        Invitation saved = invitationRepository.save(invitation);

        try {
            emailService.sendInvitationEmail(saved.getEmail(), acceptToken);
        } catch (RuntimeException e) {
            // Nobody got a link: a kept invitation would list as pending, refuse a re-invite of the
            // address, and could not be resent until it expired.
            invitationRepository.delete(saved);
            throw e;
        }

        invitationProcessor.postProcessInvitationCreated(saved);

        log.info("Created invitation id={} email={} expiresAt={} ", saved.getId(), saved.getEmail(), saved.getExpiresAt());

        return invitationMapper.toResponse(saved);
    }

    private static final Pattern EMAIL = Pattern.compile(ValidEmail.DEFAULT_REGEX);

    /** The invitations sent, in input order, and an error per email that was not, keyed ["emails", "<index>"]. */
    public record InviteUsersResult(List<InvitationResponse> invitations, List<MutationError> errors) {
    }

    /**
     * Invites each email on its own with the tenant's default access (today's Admin while roles are off): one
     * that cannot be invited is reported and the rest are still sent.
     */
    public InviteUsersResult inviteUsers(List<String> emails) {
        return send(emails, email -> CreateInvitationRequest.builder().email(email).build());
    }

    /**
     * Invites each email on its own with the role and customers asked for, checked once before any email goes
     * out.
     */
    public InviteUsersResult inviteUsers(List<String> emails, MemberAssignment requested) {
        AccessAssignment access = userAccessService.requireAssignable(requested.roleId(), requested.scope())
                .toAssignment();
        return send(emails, email -> CreateInvitationRequest.builder().email(email).access(access).build());
    }

    private InviteUsersResult send(List<String> emails, Function<String, CreateInvitationRequest> requestFor) {
        List<InvitationResponse> invitations = new ArrayList<>();
        List<MutationError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < emails.size(); i++) {
            String email = emails.get(i) == null ? "" : emails.get(i).trim();
            String problem = null;
            if (!EMAIL.matcher(email).matches()) {
                problem = "Invalid email format";
            } else if (!seen.add(email.toLowerCase(Locale.ROOT))) {
                problem = "Listed twice";
            } else {
                problem = openInvitationProblem(email);
                if (problem != null) {
                    apiServiceAudit.recordInvitationRefused(email, problem);
                }
            }
            if (problem == null) {
                CreateInvitationRequest request = requestFor.apply(email);
                try {
                    invitations.add(apiServiceAudit.inviteUser(email, () -> createInvitation(request)));
                } catch (BaseException e) {
                    problem = e.getMessage();
                } catch (RuntimeException e) {
                    log.error("Failed to invite {}", email, e);
                    problem = "Could not send the invitation. Please try again.";
                }
            }
            if (problem != null) {
                errors.add(MutationError.builder().field(List.of("emails", String.valueOf(i))).message(problem).build());
            }
        }
        return new InviteUsersResult(invitations, errors);
    }

    /**
     * Why the address cannot be invited again, or null when it has no open invitation or already belongs to a
     * user (the create refuses that): a second one would be a second row in the list and a second email.
     */
    private String openInvitationProblem(String email) {
        String lowercase = email.toLowerCase(Locale.ROOT);
        if (userService.existsActiveUserByEmail(lowercase)) {
            return null;
        }
        // Stored lowercased (InvitationMapper.toEntity).
        List<Invitation> open = invitationRepository.findAllByEmailAndStatus(lowercase, InvitationStatus.PENDING);
        if (open.isEmpty()) {
            return null;
        }
        Instant now = Instant.now();
        boolean live = open.stream().anyMatch(invitation -> invitation.getExpiresAt() == null
                || invitation.getExpiresAt().isAfter(now));
        return live ? "Already invited" : "Already invited and expired: resend that invitation";
    }

    /** Upper bound for a REST page; lower it once no client asks for every invitation in one page. */
    static final int MAX_REST_PAGE_SIZE = 1000;

    /** The order of the GraphQL connection, so a REST page and a GraphQL page agree. */
    static final Sort INVITATION_ORDER = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id"));

    public InvitationPageResponse listInvitations(int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_REST_PAGE_SIZE),
                INVITATION_ORDER);
        Page<Invitation> p = invitationRepository.findByStatusNotIn(
                List.of(InvitationStatus.ACCEPTED, InvitationStatus.REVOKED),
                pageable
        );
        return InvitationPageResponse.builder()
                .items(p.getContent().stream().map(invitationMapper::toResponse).toList())
                .page(p.getNumber())
                .size(p.getSize())
                .totalElements(p.getTotalElements())
                .totalPages(p.getTotalPages())
                .hasNext(p.hasNext())
                .build();
    }

    /** Open (PENDING in storage) invitations; EXPIRED is a PENDING one past its {@code expiresAt}. */
    public CountedGenericQueryResult<InvitationResponse> queryInvitations(InvitationFilterInput filter, String search,
                                                                         CursorPaginationCriteria pagination) {
        CursorPaginationCriteria page = pagination.normalize();
        InvitationListFilter listFilter = toListFilter(filter, search);
        Instant now = Instant.now();
        long filteredCount = invitationRepository.countOpenInvitations(listFilter, now);
        List<Invitation> fetched = invitationRepository.findOpenInvitationsPage(
                listFilter, now, page.getCursor(), page.isBackward(), page.getLimit() + 1);
        CursorPage<Invitation> cursorPage = CursorPage.assemble(fetched, page);
        List<InvitationResponse> items = cursorPage.items().stream()
                .map(invitationMapper::toResponse)
                .toList();
        return CountedGenericQueryResult.<InvitationResponse>builder()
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
     * Counts each status and role under the search and the other funnel's ticks, but not its own funnel's, so
     * ticking within a funnel keeps all of it on offer. Zero counts included.
     */
    public InvitationFilters invitationFilters(InvitationFilterInput filter, String search) {
        InvitationListFilter listFilter = toListFilter(filter, search);
        Instant now = Instant.now();
        return new InvitationFilters(
                List.of(new FilterOption<>(com.openframe.api.dto.invitation.InvitationStatus.PENDING,
                                (int) invitationRepository.countOpenInvitations(listFilter.withExpired(false), now)),
                        new FilterOption<>(com.openframe.api.dto.invitation.InvitationStatus.EXPIRED,
                                (int) invitationRepository.countOpenInvitations(listFilter.withExpired(true), now))),
                Arrays.stream(UserRole.values())
                        .map(role -> new FilterOption<>(role, (int) invitationRepository.countOpenInvitations(
                                listFilter.withRoles(grantedFor(List.of(role))), now)))
                        .toList());
    }

    private static InvitationListFilter toListFilter(InvitationFilterInput filter, String search) {
        return filter == null
                ? new InvitationListFilter(null, null, search)
                : new InvitationListFilter(filter.expiredOnly(), grantedFor(filter.getRoles()), search);
    }

    /** An open invitation by id; accepted and revoked ones are not exposed. */
    public Optional<InvitationResponse> findOpenInvitation(String id) {
        return invitationRepository.findById(id)
                .filter(invitation -> InvitationStatus.PENDING.equals(invitation.getStatus()))
                .map(invitationMapper::toResponse);
    }

    private static String cursorOf(InvitationResponse invitation) {
        return CursorCodec.encode(InvitationPageCursor.of(invitation.getCreatedAt(), invitation.getId()));
    }

    @Audited(action = INVITATION_REVOKE, targetId = "#id")
    public void revokeInvitation(String id) {
        // By tenant, as resend: findById is not tenant-filtered.
        Invitation invitation = invitationRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .orElseThrow(() -> new NotFoundException("Invitation not found"));

        if (!InvitationStatus.PENDING.equals(invitation.getStatus())) {
            throw new ConflictException("Only pending invitations can be revoked");
        }

        invitation.setStatus(InvitationStatus.REVOKED);
        Invitation revokedInvitation = invitationRepository.save(invitation);

        invitationProcessor.postProcessInvitationRevoked(revokedInvitation);
    }

    /**
     * The access a resend of the invitation {@code invitationId} would give: its stored role and customers, or the
     * legacy roles of an invitation from before roles (Admin); empty when the tenant has no such invitation.
     */
    public Optional<MemberAssignment> storedAccessOf(String invitationId) {
        return invitationRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), invitationId)
                .map(invitation -> MemberAssignment.of(invitation.getAccess(), roleNamesOf(invitation)));
    }

    private static List<String> roleNamesOf(Invitation invitation) {
        return invitation.getRoles() == null ? List.of() : invitation.getRoles().stream().map(Enum::name).toList();
    }

    @Audited(action = INVITATION_RESEND, targetId = "#expiredInvitationId",
            details = @AuditDetail(key = INVITATION_IDS, value = "{T(com.openframe.core.util.Sha256).hex(#result.id)}"))
    public InvitationResponse renewInvitation(String expiredInvitationId) {
        // By tenant: findById is not tenant-filtered, and a resend copies the invitation's access.
        Invitation old = invitationRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), expiredInvitationId)
                .orElseThrow(() -> new NotFoundException("Invitation not found"));

        // Validate status and time-based expiration to avoid inconsistent states
        if (!InvitationStatus.PENDING.equals(old.getStatus())) {
            throw new ConflictException("Only pending invitations can be resent");
        }
        if (old.getExpiresAt() == null || !old.getExpiresAt().isBefore(Instant.now())) {
            throw new ConflictException("Only expired invitations can be resent");
        }

        CreateInvitationRequest req = CreateInvitationRequest.builder()
                .email(old.getEmail())
                .roles(old.getRoles().stream().map(r -> Role.valueOf(r.name())).toList())
                .access(old.getAccess())
                .build();

        InvitationResponse created = createInvitation(req);

        old.setStatus(InvitationStatus.REVOKED);
        Invitation revoked = invitationRepository.save(old);
        invitationProcessor.postProcessInvitationRevoked(revoked);

        log.info("Resent invitation from id={} to new id={} email={}",
                old.getId(), created.getId(), created.getEmail());
        return created;
    }
}


