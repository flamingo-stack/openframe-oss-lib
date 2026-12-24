package com.openframe.api.service.ticket;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.PositionPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.ReorderTicketInput;
import com.openframe.api.dto.ticket.SystemTicketCommand;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.exception.ticket.TicketExternalRefConflictException;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.exception.ticket.TicketRequesterRefusedException;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.api.service.ticket.spi.TicketWriteInterceptor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.data.document.ticket.TicketRepeatDigest;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.openframe.api.util.AuthPrincipalUtils.*;
import static com.openframe.data.document.audit.AuditAction.TICKET_ASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_CREATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_DEVICE_UNLINK;
import static com.openframe.data.document.audit.AuditAction.TICKET_ORGANIZATION_UNLINK;
import static com.openframe.data.document.audit.AuditAction.TICKET_REQUESTER_UNLINK;
import static com.openframe.data.document.audit.AuditAction.TICKET_UNASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.ARTICLE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ASSIGNEE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.EXTERNAL_ID;
import static com.openframe.data.document.audit.AuditDetailKey.EXTERNAL_SYSTEM;
import static com.openframe.data.document.audit.AuditDetailKey.INSIGHT_GROUP_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.INSIGHT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_ID;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.REQUESTER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS_ID;
import static com.openframe.data.document.audit.AuditDetailKey.TAG_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TICKET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TITLE;
import static com.openframe.data.document.audit.AuditDetailKey.VIA;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

/**
 * Ticket domain core: querying, creation, field updates, assignment and the legacy (lifecycle-off)
 * status machine. Shared by the dashboard GraphQL API (AI Agent) and the external REST API; side
 * effects that belong to other subsystems are published through {@link TicketEventListener}.
 */
@Service
@Slf4j
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketService {

    public static final String ESCALATION_TRANSITION_REASON =
            "Escalated to a human technician at the user's request.";

    private final TicketRepository ticketRepository;
    private final TicketNumberService ticketNumberService;
    private final TicketTagService ticketTagService;
    private final TicketIdsForFilter ticketIdsForFilter;
    private final TicketQueryFilterMapper ticketQueryFilterMapper;
    private final MachineRepository machineRepository;
    private final OrganizationRepository organizationRepository;
    private final UserRepository userRepository;
    private final AssignmentService assignmentService;
    private final TicketLifecycleService ticketLifecycleService;
    private final TicketResolverStamp ticketResolverStamp;
    private final ClientOwnerScopeResolver clientOwnerScopeResolver;
    private final List<TicketEventListener> listeners;
    private final ApiAudit apiAudit;
    private final TicketRequesters ticketRequesters;
    private final SignInMark signInMark;

    private TicketWriteInterceptor writeInterceptor = TicketWriteInterceptor.NONE;

    // Optional: a service without an interceptor writes tickets directly.
    @Autowired(required = false)
    void setWriteInterceptor(TicketWriteInterceptor writeInterceptor) {
        this.writeInterceptor = writeInterceptor;
    }

    public CountedGenericQueryResult<Ticket> getTickets(AuthPrincipal principal,
                                                        TicketFilterInput filter,
                                                        CursorPaginationCriteria pagination,
                                                        String search,
                                                        SortInput sort) {
        CursorPaginationCriteria requested = pagination != null ? pagination : new CursorPaginationCriteria();
        CursorPosition position = requested.hasCursor()
                ? new CursorPosition.RowId(requested.getCursor())
                : new CursorPosition.None();
        PositionPaginationCriteria fromRow = PositionPaginationCriteria.builder()
                .position(position)
                .limit(requested.getLimit())
                .backward(requested.isBackward())
                .build();

        return queryTickets(principal, filter, fromRow, search, sort,
                (ticket, sortField, sortDirection) -> ticket.getId());
    }

    public CountedGenericQueryResult<Ticket> getTicketsByPosition(AuthPrincipal principal,
                                                                  TicketFilterInput filter,
                                                                  PositionPaginationCriteria pagination,
                                                                  String search,
                                                                  SortInput sort) {
        PositionPaginationCriteria requested = pagination != null
                ? pagination
                : PositionPaginationCriteria.builder().build();

        return queryTickets(principal, filter, requested, search, sort, this::keysetCursor);
    }

    private CountedGenericQueryResult<Ticket> queryTickets(AuthPrincipal principal,
                                                           TicketFilterInput filter,
                                                           PositionPaginationCriteria pagination,
                                                           String search,
                                                           SortInput sort,
                                                           PageCursorIssuer cursors) {
        refuseRequesterFilterOfDevice(principal, filter);
        ClientOwnerScope ownerScope = clientOwnerScopeResolver.isOwnerScoped(principal)
                ? clientOwnerScopeResolver.scopeOf(principal)
                : null;

        log.debug("Querying tickets for {} with filter: {}, pagination: {}, search: '{}', sort: {}",
                principal.getActorType(), filter, pagination, search, sort);

        PositionPaginationCriteria paging = pagination.normalize();
        Query query = buildTicketQuery(principal, filter, search, ownerScope);
        long filteredCount = ticketRepository.countTickets(query);

        String sortField = validateSortField(sort);
        String sortDirection = sort != null && sort.getDirection() != null
                ? sort.getDirection().name()
                : SortDirection.DESC.name();
        int limit = paging.getLimit();
        List<Ticket> fetched = ticketRepository.findTicketsWithCursor(
                query, paging.getPosition(), paging.isBackward(), limit + 1, sortField, sortDirection);
        CursorPage<Ticket> page = CursorPage.assemble(fetched, paging);
        PageInfo pageInfo = buildPageInfo(page, ticket -> cursors.cursorOf(ticket, sortField, sortDirection));

        return CountedGenericQueryResult.<Ticket>builder()
                .items(page.items())
                .pageInfo(pageInfo)
                .filteredCount((int) filteredCount)
                .build();
    }

    private String keysetCursor(Ticket ticket, String sortField, String sortDirection) {
        KeysetCursor cursor = ticketRepository.keysetCursor(ticket, sortField, sortDirection);
        return cursor.encode();
    }

    public Optional<Ticket> getTicket(AuthPrincipal principal, @NotBlank String ticketId) {
        log.debug("Getting ticket: {} for {}", ticketId, principal.getActorType());

        if (!clientOwnerScopeResolver.isOwnerScoped(principal)) {
            return ticketRepository.findById(ticketId);
        }
        ClientOwnerScope scope = clientOwnerScopeResolver.scopeOf(principal);
        return ticketRepository.findById(ticketId).filter(scope::allows);
    }

    public Optional<Ticket> getTicketByNumber(AuthPrincipal principal, Integer ticketNumber) {
        log.debug("Getting ticket #{} for {}", ticketNumber, principal.getActorType());

        if (!clientOwnerScopeResolver.isOwnerScoped(principal)) {
            return ticketRepository.findByTicketNumber(ticketNumber);
        }
        ClientOwnerScope scope = clientOwnerScopeResolver.scopeOf(principal);
        return ticketRepository.findByTicketNumber(ticketNumber).filter(scope::allows);
    }

    public Optional<Ticket> findByIdOrNumber(AuthPrincipal principal, String ticketId, Integer ticketNumber) {
        if (hasText(ticketId)) {
            return getTicket(principal, ticketId);
        }
        if (ticketNumber == null) {
            throw new ValidationException("ticketId or ticketNumber is required");
        }
        return getTicketByNumber(principal, ticketNumber);
    }

    @Transactional
    @Audited(action = TICKET_CREATE, targetId = "#result.id", targetName = "#input.title",
            organizationId = "#input.organizationId", deviceId = "#input.deviceId",
            details = {
                    @AuditDetail(key = STATUS_ID, value = "#input.statusId", onlyWhenNoResult = true),
                    @AuditDetail(key = ASSIGNEE_ID, value = "#input.assigneeId", onlyWhenNoResult = true),
                    @AuditDetail(key = DEVICE_ID, value = "#input.deviceId", onlyWhenNoResult = true),
                    @AuditDetail(key = ORGANIZATION_ID, value = "#input.organizationId", onlyWhenNoResult = true),
                    @AuditDetail(key = VIA, value = "#principal.actorType == "
                            + "T(com.openframe.security.authentication.ActorType).AGENT "
                            + "? T(com.openframe.data.document.audit.AuditVia).FORM.value : null"),
                    @AuditDetail(key = TAG_IDS, value = "#input.tagIds", onlyWhenNoResult = true),
                    @AuditDetail(key = ORGANIZATION_IDS,
                            value = "#input.assignedOrganizationIds", onlyWhenNoResult = true),
                    @AuditDetail(key = DEVICE_IDS, value = "#input.assignedDeviceIds", onlyWhenNoResult = true),
                    @AuditDetail(key = TICKET_IDS, value = "#input.assignedTicketIds", onlyWhenNoResult = true),
                    @AuditDetail(key = ARTICLE_IDS,
                            value = "#input.assignedKnowledgeArticleIds", onlyWhenNoResult = true),
                    @AuditDetail(key = INSIGHT_IDS, value = "{#input.insightId}", onlyWhenNoResult = true),
                    @AuditDetail(key = INSIGHT_GROUP_IDS, value = "{#input.insightGroupId}", onlyWhenNoResult = true),
                    @AuditDetail(key = REQUESTER_ID, value = "#input.requesterId", onlyWhenNoResult = true)})
    public Ticket createTicket(AuthPrincipal principal, CreateTicketInput input) {
        log.info("Creating ticket by {} {}", principal.getActorType(), principal.getDisplayName());

        boolean isAgentCreated = isAgent(principal);
        if (isAgentCreated && input.getRequesterId() != null) {
            throw TicketRequesterRefusedException.forbidden();
        }

        Ticket ticket = Ticket.builder()
                .ticketNumber(ticketNumberService.getNextTicketNumber())
                .title(input.getTitle())
                .description(input.getDescription())
                .creationSource(isAgentCreated ? TicketCreationSource.FAE_FORM : adminCreationSource(input))
                .build();

        if (isAgentCreated) {
            populateClientOrigin(ticket, principal);
            applyInitialStatus(ticket, TicketStatusKind.TECH_REQUIRED);
        } else {
            ticket.setOwner(new AdminTicketOwner(principal.getId()));
            populateAdminFields(ticket, input);
            assignmentService.requireVisibleTargets(input.getAssignedOrganizationIds(), input.getAssignedDeviceIds(),
                    input.getAssignedTicketIds());
            if (hasText(input.getInsightGroupId())) {
                ticket.setType(TicketType.INCIDENT);
            }
            TicketExternalRef externalRef = input.getExternalRef() == null ? null : input.getExternalRef().normalized();
            requireExternalRefFree(externalRef, null);
            ticket.setExternalRef(externalRef);
            String dedupKey = TicketDedupKeys.normalize(input.getDedupKey());
            applyDedupKey(ticket, dedupKey);
            // Manually (admin) created tickets pick a custom status (default: first custom),
            // never AI_ASSISTANCE which is reserved for the AI assistant.
            applyManualStatusIfLifecycle(ticket, input.getStatusId());
        }

        Ticket savedTicket = saveHoldingExternalRef(() -> saveNew(principal, ticket), ticket.getExternalRef());
        log.info("Created ticket #{} with ID: {}", savedTicket.getTicketNumber(), savedTicket.getId());

        if (isAdmin(principal)) {
            String ticketId = savedTicket.getId();
            ticketTagService.createTagAssignments(savedTicket.getId(), input.getTagIds());
            createAssignments(ticketId, AssignmentTargetType.ORGANIZATION, input.getAssignedOrganizationIds());
            createAssignments(ticketId, AssignmentTargetType.DEVICE, input.getAssignedDeviceIds());
            createAssignments(ticketId, AssignmentTargetType.TICKET, input.getAssignedTicketIds());
            createAssignments(ticketId, AssignmentTargetType.KNOWLEDGE_ARTICLE, input.getAssignedKnowledgeArticleIds());
            linkInsight(input.getInsightId(), ticketId);
            linkInsightGroup(input.getInsightGroupId(), ticketId);
        }

        listeners.forEach(listener -> listener.onTicketCreated(savedTicket, input, principal));
        return savedTicket;
    }

    /**
     * Creates a ticket for a client conversation started without a form. Title is null initially
     * (set later by the conversational layer) and status is ACTIVE because the AI handles it.
     */
    @Transactional
    @Audited(action = TICKET_CREATE, targetId = "#result.id",
            details = @AuditDetail(key = VIA, value = "T(com.openframe.data.document.audit.AuditVia).DIALOG.value"))
    public Ticket createTicketFromDialog(AuthPrincipal principal) {
        return newDialogTicket(principal, null);
    }

    @Transactional
    @Audited(action = TICKET_CREATE, targetId = "#result.id",
            details = @AuditDetail(key = VIA, value = "T(com.openframe.data.document.audit.AuditVia).DIALOG.value"))
    public Ticket createTicketFromDialog(AuthPrincipal principal, ClientTicketOwner chatOwner) {
        return newDialogTicket(principal, chatOwner);
    }

    private Ticket newDialogTicket(AuthPrincipal principal, ClientTicketOwner chatOwner) {
        log.info("Creating ticket from dialog for {}", principal.getDisplayName());

        Ticket ticket = Ticket.builder()
                .ticketNumber(ticketNumberService.getNextTicketNumber())
                .creationSource(TicketCreationSource.FAE_DIALOG)
                .build();

        populateClientOrigin(ticket, principal, chatOwner);
        applyInitialStatus(ticket, TicketStatusKind.AI_ASSISTANCE);

        Ticket savedTicket = saveNew(principal, ticket);
        log.info("Created ticket #{} from dialog", savedTicket.getTicketNumber());

        return savedTicket;
    }

    @Transactional
    @Audited(action = TICKET_CREATE, targetId = "#result.id", targetName = "#title",
            details = @AuditDetail(key = VIA,
                    value = "T(com.openframe.data.document.audit.AuditVia).ESCALATION.value"))
    public Ticket createEscalationTicket(AuthPrincipal principal, ClientTicketOwner chatOwner, String title,
                                         String description) {
        return newEscalationTicket(principal, chatOwner, title, description);
    }

    @Transactional
    public Ticket createSystemTicket(SystemTicketCommand command) {
        Integer ticketNumber = ticketNumberService.getNextTicketNumber();
        Ticket ticket = SystemTicketFields.newTicket(command, ticketNumber);

        String statusId = command.getStatusId();
        String assigneeId = command.getAssigneeId();
        String organizationId = command.getOrganizationId();
        String deviceId = command.getDeviceId();
        ticketLifecycleService.applySystemInitialStatus(ticket, statusId);
        activeAssignee(assigneeId).ifPresent(user -> setAssignee(ticket, user));
        activeOrganization(organizationId).ifPresent(organization -> setOrganization(ticket, organization));
        existingDevice(deviceId).ifPresent(device -> setDevice(ticket, device));
        ticketRequesters.fillFromEmail(ticket);

        Ticket savedTicket = saveNew(null, ticket);
        log.info("Created {} ticket #{} with ID: {}", savedTicket.getCreationSource(), savedTicket.getTicketNumber(),
                savedTicket.getId());

        listeners.forEach(listener -> listener.onTicketCreatedBySystem(savedTicket));
        return savedTicket;
    }

    /**
     * Creates a dialog-originated escalation ticket already in the TECH_REQUIRED bucket.
     * Stamps FAE_DIALOG provenance and applies the lifecycle status when enabled.
     */
    @Transactional
    @Audited(action = TICKET_CREATE, targetId = "#result.id", targetName = "#title",
            details = @AuditDetail(key = VIA,
                    value = "T(com.openframe.data.document.audit.AuditVia).ESCALATION.value"))
    public Ticket createEscalationTicket(AuthPrincipal principal, String title, String description) {
        return newEscalationTicket(principal, null, title, description);
    }

    private Ticket newEscalationTicket(AuthPrincipal principal, ClientTicketOwner chatOwner, String title,
                                       String description) {
        log.info("Creating escalation ticket from dialog for {}", principal.getDisplayName());

        Ticket ticket = Ticket.builder()
                .ticketNumber(ticketNumberService.getNextTicketNumber())
                .title(title)
                .description(description)
                .creationSource(TicketCreationSource.FAE_DIALOG)
                .build();

        populateClientOrigin(ticket, principal, chatOwner);
        applyInitialStatus(ticket, TicketStatusKind.TECH_REQUIRED);

        Ticket savedTicket = saveNew(principal, ticket);
        log.info("Created escalation ticket #{}", savedTicket.getTicketNumber());

        return savedTicket;
    }

    /**
     * Moves the dialog's existing ticket into TECH_REQUIRED, returning empty when it cannot legally get
     * there so the caller opens a fresh ticket. On lifecycle-off tenants the move is applied by the
     * dialog status sync; on lifecycle-on tenants only an AI_ASSISTANCE ticket may transition (an
     * already-TECH_REQUIRED one is a no-op).
     *
     * <p>Re-ranked to the top of the column on transition, same as a freshly created escalation
     * ticket ({@code computeTopOrder} below) — {@code transition()} only moves statusId/statusKind
     * and never touches order, so without this a reused ticket (the common case: a dialog almost
     * always already has one) kept its position from whenever it was originally created, making
     * "just escalated" tickets sort oldest-first among themselves on the board.
     */
    @Transactional
    public Optional<Ticket> moveExistingTicketToTechRequired(AuthPrincipal principal, Ticket ticket, String reason) {
        TicketStatusKind currentKind = ticket.getStatusKind();
        if (currentKind == TicketStatusKind.TECH_REQUIRED) {
            return Optional.of(ticket);
        }
        if (currentKind != TicketStatusKind.AI_ASSISTANCE) {
            return Optional.empty();
        }
        Ticket transitioned = ticketLifecycleService.transitionToKind(
                principal, ticket.getId(), TicketStatusKind.TECH_REQUIRED, reason);
        Ticket savedTicket = saveAtTopOfStatusColumn(transitioned);
        return Optional.of(savedTicket);
    }

    @Transactional
    @Audited(action = TICKET_UPDATE, targetId = "#ticketId",
            details = {
                    @AuditDetail(key = TITLE, value = "#input.title", onlyWhenNoResult = true),
                    @AuditDetail(key = DEVICE_ID, value = "#input.deviceId", onlyWhenNoResult = true),
                    @AuditDetail(key = ORGANIZATION_ID, value = "#input.organizationId", onlyWhenNoResult = true),
                    @AuditDetail(key = ASSIGNEE_ID, value = "#input.assigneeId", onlyWhenNoResult = true),
                    @AuditDetail(key = TAG_IDS, value = "#input.tagIds", onlyWhenNoResult = true)})
    public Ticket updateTicket(AuthPrincipal principal, @NotBlank String ticketId, UpdateTicketInput input) {
        validateAdminAccess(principal);
        log.info("Updating ticket {} by user: {}", ticketId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);

        if (input.getTitle() != null) {
            ticket.setTitle(input.getTitle());
        }
        if (input.getDescription() != null) {
            ticket.setDescription(input.getDescription());
        }
        String organizationIdBefore = ticket.getOrganizationId();
        String requesterIdBefore = requesterIdOf(ticket);
        if (input.getDeviceId() != null || input.getOrganizationId() != null) {
            populateDeviceAndOrganization(ticket, input.getDeviceId(), input.getOrganizationId());
        }
        ticketRequesters.apply(ticket, input.getRequesterId(), organizationIdBefore);
        String assigneeBefore = ticket.getAssignedTo();
        String assigneeNameBefore = ticket.getAssignedName();
        if (input.getAssigneeId() != null) {
            populateAssignee(ticket, input.getAssigneeId());
        }

        Ticket savedTicket = ticketRepository.save(ticket);
        apiAudit.recordTicketAssigneeChange(ticketId, input.getAssigneeId(), assigneeBefore, assigneeNameBefore,
                savedTicket);

        apiAudit.recordTicketRequesterChange(savedTicket.getId(), requesterIdBefore, requesterIdOf(savedTicket));

        ticketTagService.syncTagAssignments(savedTicket.getId(), input.getTagIds());

        listeners.forEach(listener -> listener.onTicketUpdated(savedTicket, input, principal));
        return savedTicket;
    }

    @Transactional
    @Audited(action = TICKET_ASSIGN, targetId = "#ticketId",
            details = @AuditDetail(key = ASSIGNEE_ID, value = "#assigneeId"))
    public Ticket assignTicket(AuthPrincipal principal, @NotBlank String ticketId, @NotBlank String assigneeId) {
        validateAdminAccess(principal);
        log.info("Assigning ticket {} to user {} by: {}", ticketId, assigneeId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);
        populateAssignee(ticket, assigneeId);
        Ticket savedTicket = ticketRepository.save(ticket);
        listeners.forEach(listener -> listener.onTicketAssigned(savedTicket, principal));
        return savedTicket;
    }

    @Transactional
    @Audited(action = TICKET_ASSIGN, targetId = "#ticketId",
            details = {
                    @AuditDetail(key = ASSIGNEE_ID, value = "#principal.id"),
                    @AuditDetail(key = VIA, value = "T(com.openframe.data.document.audit.AuditVia).DIRECT_MODE.value")})
    public void autoAssignToSelfIfUnassigned(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);

        Ticket ticket = getById(ticketId);
        if (hasAssignee(ticket)) {
            log.debug("Ticket {} already assigned to {} — skipping auto-assign on direct chat start",
                    ticketId, ticket.getAssignedTo());
            return;
        }

        String adminId = principal.getId();
        populateAssignee(ticket, adminId);
        ticketRepository.save(ticket);
        log.info("Auto-assigned ticket {} to admin {} on direct chat start", ticketId, adminId);
    }

    @Transactional
    @Audited(action = TICKET_UPDATE, targetId = "#ticketId",
            details = {
                    @AuditDetail(key = EXTERNAL_SYSTEM, value = "#externalRef.system", onlyWhenNoResult = true),
                    @AuditDetail(key = EXTERNAL_ID, value = "#externalRef.externalId", onlyWhenNoResult = true)})
    public Ticket setExternalRef(AuthPrincipal principal, @NotBlank String ticketId, @NotNull @Valid TicketExternalRef externalRef) {
        validateAdminAccess(principal);
        Ticket ticket = getById(ticketId);
        TicketExternalRef normalized = externalRef.normalized();
        if (normalized.equals(ticket.getExternalRef())) {
            return ticket;
        }
        requireExternalRefFree(normalized, ticketId);
        ticket.setExternalRef(normalized);
        return saveHoldingExternalRef(() -> ticketRepository.save(ticket), normalized);
    }

    @Transactional
    @Audited(action = TICKET_UPDATE, targetId = "#ticketId")
    public Ticket clearExternalRef(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);
        Ticket ticket = getById(ticketId);
        if (ticket.getExternalRef() == null) {
            return ticket;
        }
        ticket.setExternalRef(null);
        return ticketRepository.save(ticket);
    }

    @Transactional
    @Audited(action = TICKET_UNASSIGN, targetId = "#ticketId")
    public Ticket unassignTicket(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);
        log.info("Unassigning ticket {} by: {}", ticketId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);
        ticket.setAssignedTo(null);
        ticket.setAssignedName(null);

        return ticketRepository.save(ticket);
    }

    @Transactional
    @Audited(action = TICKET_DEVICE_UNLINK, targetId = "#ticketId")
    public Ticket unlinkDeviceFromTicket(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);
        log.info("Unlinking device from ticket {} by: {}", ticketId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);
        ticket.setDeviceId(null);
        ticket.setDeviceHostname(null);

        return ticketRepository.save(ticket);
    }

    @Transactional
    @Audited(action = TICKET_ORGANIZATION_UNLINK, targetId = "#ticketId")
    public Ticket unlinkOrganizationFromTicket(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);
        log.info("Unlinking organization from ticket {} by: {}", ticketId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);
        ticket.setOrganizationId(null);
        ticket.setOrganizationName(null);
        // Cascade: device cannot exist without organization
        ticket.setDeviceId(null);
        ticket.setDeviceHostname(null);

        return ticketRepository.save(ticket);
    }

    @Transactional
    @Audited(action = TICKET_REQUESTER_UNLINK, targetId = "#ticketId")
    public Ticket unlinkRequesterFromTicket(AuthPrincipal principal, @NotBlank String ticketId) {
        validateAdminAccess(principal);
        log.info("Unlinking requester from ticket {} by: {}", ticketId, principal.getDisplayName());

        Ticket ticket = getById(ticketId);
        boolean hasRequester = ticket.getRequesterPerson() != null;
        ticketRequesters.clear(ticket);

        return hasRequester ? ticketRepository.save(ticket) : ticket;
    }

    @Transactional
    public Ticket reorderTicket(AuthPrincipal principal, ReorderTicketInput input) {
        validateAdminAccess(principal);
        return ticketLifecycleService.reorderTicket(principal, input);
    }

    @Transactional
    public int archiveResolvedTickets(AuthPrincipal principal, TicketFilterInput filter) {
        log.info("Archiving resolved tickets by: {}, filter: {}", principal.getDisplayName(), filter);

        List<String> archivedIds = ticketLifecycleService.archiveResolvedTickets(principal, filter);
        log.info("Archived {} resolved tickets", archivedIds.size());
        return archivedIds.size();
    }

    public List<Ticket> findByIds(List<String> ticketIds) {
        return ticketRepository.findByIdIn(ticketIds);
    }

    public boolean existsOnPrimary(String ticketId) {
        return ticketRepository.existsByIdFromPrimary(ticketId);
    }

    public Ticket getById(String ticketId) {
        return ticketRepository.findById(ticketId)
                .orElseThrow(() -> new TicketNotFoundException(ticketId));
    }

    public Machine requireMachine(String machineId) {
        return machineRepository.findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found by machineId: " + machineId));
    }

    public Organization requireOrganization(String organizationId) {
        return organizationRepository.findByOrganizationId(organizationId)
                .orElseThrow(() -> new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found by organizationId: " + organizationId));
    }

    public User requireAssignee(String assigneeId) {
        return userRepository.findById(assigneeId)
                .orElseThrow(() -> new NotFoundException(ErrorCode.USER_NOT_FOUND, "User not found: " + assigneeId));
    }

    public void requireCreationReferences(CreateTicketInput input) {
        String organizationId = input.getOrganizationId();
        String deviceId = input.getDeviceId();
        if (deviceId != null) {
            Machine device = requireMachine(deviceId);
            organizationId = organizationId == null ? device.getOrganizationId() : organizationId;
        }
        Optional.ofNullable(organizationId).ifPresent(this::requireOrganization);
        Optional.ofNullable(input.getAssigneeId()).ifPresent(this::requireAssignee);
        if (input.getRequesterId() != null) {
            ticketRequesters.requireAllowed(input.getRequesterId(), organizationId);
        }
    }

    // ---------- internals ----------

    // Columns are grouped by statusId, so a new ticket's top rank is computed against its statusId
    // column. Requires the lifecycle status to be applied beforehand.
    private String computeTopOrder(Ticket ticket) {
        return ticketLifecycleService.computeRankAtTop(ticket.getStatusId());
    }

    // An alert ticket starts with its key active, no repeats, and its own content as the last recorded one.
    private static void applyDedupKey(Ticket ticket, String dedupKey) {
        if (dedupKey == null) {
            return;
        }
        ticket.setDedupKey(dedupKey);
        ticket.setDedupKeyActive(true);
        ticket.setRepeatCount(0);
        String digest = TicketRepeatDigest.of(ticket.getTitle(), ticket.getDescription());
        ticket.setLastRepeatDigest(digest);
    }

    private void requireExternalRefFree(TicketExternalRef externalRef, String ticketId) {
        if (externalRef == null) {
            return;
        }
        String holderId = ticketRepository
                .findByExternalRefSystemAndExternalRefExternalId(externalRef.getSystem(), externalRef.getExternalId())
                .map(Ticket::getId)
                .filter(foundId -> !foundId.equals(ticketId))
                .orElse(null);
        if (holderId != null) {
            throw new TicketExternalRefConflictException(holderId);
        }
    }

    // The lookup above cannot stop two concurrent requests; the unique index does, and the loser gets the same 409.
    private Ticket saveHoldingExternalRef(Supplier<Ticket> save, TicketExternalRef externalRef) {
        try {
            return save.get();
        } catch (DuplicateKeyException duplicate) {
            if (externalRef == null) {
                throw duplicate;
            }
            Ticket holder = ticketRepository
                    .findByExternalRefSystemAndExternalRefExternalId(externalRef.getSystem(), externalRef.getExternalId())
                    .orElseThrow(() -> duplicate);
            throw new TicketExternalRefConflictException(holder.getId());
        }
    }

    private Ticket saveNew(AuthPrincipal principal, Ticket ticket) {
        return writeInterceptor.onCreate(principal, () -> saveAtTopOfStatusColumn(ticket));
    }

    private Ticket saveAtTopOfStatusColumn(Ticket ticket) {
        String topOrder = computeTopOrder(ticket);
        ticket.setOrder(topOrder);
        return ticketRepository.save(ticket);
    }

    private void applyInitialStatus(Ticket ticket, TicketStatusKind kind) {
        ticketLifecycleService.applyInitialStatus(ticket, kind);
    }

    private static TicketCreationSource adminCreationSource(CreateTicketInput input) {
        return input.getCreationSource() != null ? input.getCreationSource() : TicketCreationSource.ADMIN_DASHBOARD;
    }

    private void applyManualStatusIfLifecycle(Ticket ticket, String requestedStatusId) {
        ticketLifecycleService.applyManualInitialStatus(ticket, requestedStatusId);
    }

    private Query buildTicketQuery(AuthPrincipal principal, TicketFilterInput filter,
                                   String search, ClientOwnerScope ownerScope) {
        TicketQueryFilter queryFilter = ticketQueryFilterMapper.toQueryFilter(filter);
        List<String> restrictToTicketIds = ticketIdsForFilter.resolve(principal, filter);
        return ticketRepository.buildTicketQuery(queryFilter, search, restrictToTicketIds, ownerScope);
    }

    public void setPendingApproval(String ticketId, boolean pending) {
        ticketRepository.updatePendingApproval(ticketId, pending);
        log.debug("Ticket {} pending-approval flag set to {}", ticketId, pending);
    }

    private PageInfo buildPageInfo(CursorPage<Ticket> page, Function<Ticket, String> cursorOf) {
        List<Ticket> pageItems = page.items();
        String startCursor = pageItems.isEmpty() ? null : cursorOf.apply(pageItems.getFirst());
        String endCursor = pageItems.isEmpty() ? null : cursorOf.apply(pageItems.getLast());

        return PageInfo.builder()
                .hasNextPage(page.hasNextPage())
                .hasPreviousPage(page.hasPreviousPage())
                .startCursor(startCursor)
                .endCursor(endCursor)
                .build();
    }

    private String validateSortField(SortInput sort) {
        String field = sort != null ? sort.getField() : null;
        if (field == null || field.trim().isEmpty()) {
            return ticketRepository.getDefaultSortField();
        }
        String trimmedField = field.trim();
        if (!ticketRepository.isSortableField(trimmedField)) {
            log.warn("Invalid sort field requested: {}, using default", field);
            return ticketRepository.getDefaultSortField();
        }
        return trimmedField;
    }

    // The owner keeps the machine and the customer it belongs to right now: the snapshot the visibility rule compares.
    private void populateClientOrigin(Ticket ticket, AuthPrincipal principal) {
        String machineId = principal.getMachineId();
        if (machineId == null || machineId.isBlank()) {
            log.warn("AGENT token missing machineId for ticket creation");
            ticket.setOwner(new ClientTicketOwner(machineId, null));
            return;
        }

        Machine device = requireMachine(machineId);
        String deviceMachineId = device.getMachineId();
        String organizationId = device.getOrganizationId();
        String personId = principal.getPersonId();
        ClientTicketOwner owner = new ClientTicketOwner(deviceMachineId, organizationId, personId);
        markIfSignInIsMissing(owner);
        populateOwnerOrigin(ticket, owner, device);
    }

    private void populateClientOrigin(Ticket ticket, AuthPrincipal principal, ClientTicketOwner chatOwner) {
        if (chatOwner == null) {
            populateClientOrigin(ticket, principal);
            return;
        }
        String chatMachineId = chatOwner.getMachineId();
        String chatOrganizationId = chatOwner.getOrganizationId();
        String chatPersonId = chatOwner.getPersonId();
        Boolean chatSignInMissing = chatOwner.getSignInMissing();
        Machine device = existingDevice(chatMachineId).orElse(null);
        if (device == null) {
            ClientTicketOwner storedOwner = new ClientTicketOwner(chatMachineId, chatOrganizationId, chatPersonId);
            markAsTheChat(storedOwner, chatSignInMissing, principal);
            populateOwnerOrigin(ticket, storedOwner);
            log.debug("Device {} of the chat no longer exists, the ticket keeps the stored owner", chatMachineId);
            return;
        }
        String deviceMachineId = device.getMachineId();
        String organizationId = chatOrganizationId == null ? device.getOrganizationId() : chatOrganizationId;
        ClientTicketOwner owner = new ClientTicketOwner(deviceMachineId, organizationId, chatPersonId);
        markAsTheChat(owner, chatSignInMissing, principal);
        populateOwnerOrigin(ticket, owner, device);
    }

    private void markAsTheChat(ClientTicketOwner owner, Boolean chatSignInMissing, AuthPrincipal principal) {
        if (chatSignInMissing != null) {
            owner.setSignInMissing(chatSignInMissing);
            return;
        }
        if (principal.getPersonId() == null) {
            markIfSignInIsMissing(owner);
        }
    }

    private void markIfSignInIsMissing(ClientTicketOwner owner) {
        String organizationId = owner.getOrganizationId();
        if (owner.getPersonId() == null && signInMark.isDueAt(organizationId)) {
            owner.setSignInMissing(true);
        }
    }

    private void populateOwnerOrigin(Ticket ticket, ClientTicketOwner owner, Machine device) {
        setDevice(ticket, device);
        populateOwnerOrigin(ticket, owner);
        log.debug("Auto-populated device {} and org {} for AGENT ticket",
                device.preferredName(), ticket.getOrganizationName());
    }

    private void populateOwnerOrigin(Ticket ticket, ClientTicketOwner owner) {
        ticket.setOwner(owner);

        String organizationId = owner.getOrganizationId();
        if (organizationId != null) {
            Organization org = requireOrganization(organizationId);
            setOrganization(ticket, org);
        }
        String personId = owner.getPersonId();
        if (personId != null) {
            ticketRequesters.fillFromSignIn(ticket, personId);
        }
    }

    private void populateAdminFields(Ticket ticket, CreateTicketInput input) {
        populateDeviceAndOrganization(ticket, input.getDeviceId(), input.getOrganizationId());

        if (input.getAssigneeId() != null) {
            populateAssignee(ticket, input.getAssigneeId());
        }
        ticketRequesters.apply(ticket, input.getRequesterId(), null);
    }

    private static void refuseRequesterFilterOfDevice(AuthPrincipal principal, TicketFilterInput filter) {
        if (isAgent(principal) && filter != null && !isEmpty(filter.getRequesterIds())) {
            throw TicketRequesterRefusedException.forbidden();
        }
    }

    private static String requesterIdOf(Ticket ticket) {
        RequesterPerson requester = ticket.getRequesterPerson();
        return requester == null ? null : requester.getProfileId();
    }

    private void populateDeviceAndOrganization(Ticket ticket, String deviceId, String organizationId) {
        String resolvedOrgId = organizationId;
        if (deviceId != null) {
            Machine device = requireMachine(deviceId);
            setDevice(ticket, device);
            if (resolvedOrgId == null) {
                resolvedOrgId = device.getOrganizationId();
            } else if (!resolvedOrgId.equals(device.getOrganizationId())) {
                throw new ConflictException(ErrorCode.CONFLICT, "Device doesn't belong to selected organization");
            }
        }

        if (resolvedOrgId != null) {
            Organization org = requireOrganization(resolvedOrgId);
            setOrganization(ticket, org);
        }
    }

    private void populateAssignee(Ticket ticket, String assigneeId) {
        User user = requireAssignee(assigneeId);
        setAssignee(ticket, user);
    }

    private static void setAssignee(Ticket ticket, User assignee) {
        String assigneeId = assignee.getId();
        String assigneeName = TicketUserNames.displayName(assignee);
        ticket.setAssignedTo(assigneeId);
        ticket.setAssignedName(assigneeName);
    }

    private static void setDevice(Ticket ticket, Machine device) {
        String deviceId = device.getMachineId();
        String deviceHostname = device.preferredName();
        ticket.setDeviceId(deviceId);
        ticket.setDeviceHostname(deviceHostname);
    }

    private static void setOrganization(Ticket ticket, Organization organization) {
        String organizationId = organization.getOrganizationId();
        String organizationName = organization.getName();
        ticket.setOrganizationId(organizationId);
        ticket.setOrganizationName(organizationName);
    }

    private Optional<User> activeAssignee(String assigneeId) {
        return Optional.ofNullable(assigneeId)
                .flatMap(userRepository::findById)
                .filter(user -> user.getStatus() == UserStatus.ACTIVE);
    }

    private Optional<Organization> activeOrganization(String organizationId) {
        return Optional.ofNullable(organizationId)
                .flatMap(organizationRepository::findByOrganizationId)
                .filter(organization -> organization.getStatus() == OrganizationStatus.ACTIVE);
    }

    private Optional<Machine> existingDevice(String deviceId) {
        return Optional.ofNullable(deviceId)
                .flatMap(machineRepository::findByMachineId);
    }

    private boolean hasAssignee(Ticket ticket) {
        return hasText(ticket.getAssignedTo());
    }

    // TODO: insight is a SaaS concept and should not be named here.
    // The insight is the item and the ticket its target, the other way round from the assignments
    // above: an insight can be filed as several tickets over time.
    private void linkInsight(String insightId, String ticketId) {
        if (!hasText(insightId)) {
            return;
        }
        assignmentService.assignItem(insightId, AssignmentItemType.INSIGHT, AssignmentTargetType.TICKET, ticketId);
    }

    private void linkInsightGroup(String insightGroupId, String ticketId) {
        if (!hasText(insightGroupId)) {
            return;
        }
        assignmentService.assignItem(insightGroupId, AssignmentItemType.INSIGHT_GROUP, AssignmentTargetType.TICKET,
                ticketId);
    }

    private void createAssignments(String ticketId, AssignmentTargetType targetType, List<String> targetIds) {
        if (targetIds == null || targetIds.isEmpty()) {
            return;
        }
        targetIds.forEach(targetId -> assignmentService.assignItem(ticketId, AssignmentItemType.TICKET, targetType, targetId));
    }

    @FunctionalInterface
    private interface PageCursorIssuer {

        String cursorOf(Ticket ticket, String sortField, String sortDirection);
    }
}
