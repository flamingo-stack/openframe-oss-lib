package com.openframe.api.service.ticket;

import com.github.pravin.raha.lexorank4j.LexoRank;
import com.openframe.api.dto.ticket.ReorderTicketInput;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.exception.ticket.InvalidTicketTransitionException;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.api.exception.ticket.TicketStatusNotFoundException;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.Audited;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.targets.OssAuditTargets;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.InternalException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.api.service.ticket.TicketTransitionPolicyValidator.MANUALLY_CREATABLE_KINDS;
import static com.openframe.api.util.AuthPrincipalUtils.validateAdminAccess;
import static com.openframe.data.document.audit.AuditAction.TICKET_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.TICKET_STATUS_CHANGE;
import static com.openframe.data.document.ticket.TicketStatusKind.AI_ASSISTANCE;
import static com.openframe.data.document.ticket.TicketStatusKind.RESOLVED;
import static org.springframework.util.StringUtils.hasText;

/**
 * Lifecycle operations for custom-status tickets.
 */
@Service
@Slf4j
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketLifecycleService {

    private static final Set<TicketStatusKind> INITIAL_KINDS =
            Set.of(TicketStatusKind.AI_ASSISTANCE, TicketStatusKind.TECH_REQUIRED);

    private final TicketRepository ticketRepository;
    private final TicketStatusDefinitionRepository statusRepository;
    private final TicketTransitionPolicyValidator transitionPolicy;
    private final TenantIdProvider tenantIdProvider;
    private final TicketTagService ticketTagService;
    private final TicketIdsForFilter ticketIdsForFilter;
    private final TicketQueryFilterMapper ticketQueryFilterMapper;
    private final TicketResolverStamp ticketResolverStamp;
    private final TicketStatusHistoryService historyService;
    private final List<TicketEventListener> listeners;
    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;

    @Transactional
    public Ticket transition(AuthPrincipal principal, @Valid TransitionTicketInput input) {
        return doTransition(principal, input, TransitionSource.MANUAL);
    }

    /**
     * The un-proxied transition core: every public transactional entry of this class delegates
     * here, so internal calls never self-invoke another {@code @Transactional} method through
     * {@code this} (the proxy would be bypassed and its settings silently ignored).
     */
    private Ticket doTransition(AuthPrincipal principal, TransitionTicketInput input, TransitionSource source) {
        Map<String, Object> details = new HashMap<>();
        details.put("toStatusId", input.getToStatusId());
        details.put("reason", input.getReason());
        details.put("reopenReason", input.getReopenReason());
        return auditedMethodRunner.run(TICKET_STATUS_CHANGE, input.getTicketId(), details,
                () -> transitionTicket(principal, input, source));
    }

    private Ticket transitionTicket(AuthPrincipal principal, TransitionTicketInput input, TransitionSource source) {
        TransitionContext context = loadContext(input.getTicketId());
        Ticket ticket = context.ticket();
        TicketStatusDefinition target = transitionPolicy.validateAndResolve(ticket, input.getToStatusId());

        if (isSameStatus(context.currentStatus(), target)) {
            return context.ticket();
        }
        validateManualTransition(ticket, target, source);

        boolean reopening = isReopening(context.currentStatus(), target);
        applyTransition(context.ticket(), target);
        stampResolverIfResolved(context.ticket(), target, principal);
        if (reopening) {
            clearResolutionTrace(context.ticket());
            retakeDedupKey(context.ticket());
        }
        ticketRepository.save(context.ticket());
        String transitionReason = hasText(input.getReopenReason()) ? input.getReopenReason() : input.getReason();
        historyService.record(context.ticket(), context.currentStatus(), target, principal, transitionReason);
        for (TicketEventListener listener : listeners) {
            listener.onTicketTransitioned(context.ticket(), context.currentStatus(), target,
                    principal, reopening, input.getReopenReason());
        }

        log.info("Transitioned ticket {} {} → {} by {}",
                context.ticket().getId(), context.currentStatus().getKind(), target.getKind(),
                principal.getDisplayName());
        return context.ticket();
    }

    // A reopened alert ticket takes its key back, unless another open ticket holds it by now.
    private void retakeDedupKey(Ticket ticket) {
        String dedupKey = ticket.getDedupKey();
        if (dedupKey != null) {
            boolean heldElsewhere = ticketRepository.isDedupKeyHeldByAnotherOpenTicket(dedupKey, ticket.getId());
            ticket.setDedupKeyActive(!heldElsewhere);
        }
    }

    /**
     * A reopen is any transition out of a closed stage into an open one. It swaps the generic
     * status-change notification for the dedicated reopen one — admins read "Reopened by …", not
     * "Moved to …" — and fires the shared reopen effects for every path that lands here.
     */
    public static boolean isReopening(TicketStatusDefinition from, TicketStatusDefinition to) {
        return isClosed(from.getKind()) && !isClosed(to.getKind());
    }

    public static boolean isClosed(TicketStatusKind kind) {
        return kind == RESOLVED || kind == TicketStatusKind.ARCHIVED;
    }

    /** Forgets who/when resolved the ticket and counts the reopen; applied before the save. */
    public static void clearResolutionTrace(Ticket ticket) {
        ticket.setResolvedAt(null);
        ticket.setResolvedBy(null);
        ticket.setResolvedById(null);
        ticket.setResolvedByName(null);
        ticket.setReopenCount(ticket.getReopenCount() == null ? 1 : ticket.getReopenCount() + 1);
    }

    /** Transitions a ticket to the system status of the given kind, resolving its status id for this tenant. */
    @Transactional
    public Ticket transitionToKind(AuthPrincipal principal, String ticketId, TicketStatusKind kind, String reason) {
        TicketStatusDefinition target = requireByKind(kind);
        TransitionTicketInput input = TransitionTicketInput.builder()
                .ticketId(ticketId)
                .toStatusId(target.getId())
                .reason(reason)
                .build();
        return doTransition(principal, input, TransitionSource.AUTOMATED);
    }

    /**
     * The client-reopen entry: same transition as {@link #transitionToKind}, plus the modal's
     * "what's still not working" text riding along into the reopen effects.
     */
    @Transactional
    public void reopenToKind(AuthPrincipal principal, String ticketId, TicketStatusKind kind,
                             String reason, String reopenReason) {
        TicketStatusDefinition target = requireByKind(kind);
        TransitionTicketInput input = TransitionTicketInput.builder()
                .ticketId(ticketId)
                .toStatusId(target.getId())
                .reason(reason)
                .reopenReason(reopenReason)
                .build();
        doTransition(principal, input, TransitionSource.AUTOMATED);
    }

    public List<TicketStatusDefinition> availableTransitionsFor(AuthPrincipal principal, Ticket ticket) {
        return transitionPolicy.allowedNext(ticket);
    }

    /**
     * Stamps a newly created ticket with the system status of the given kind. Only the two entry
     * kinds are allowed: a ticket starts either with the assistant or in the technician queue.
     */
    public void applyInitialStatus(Ticket ticket, TicketStatusKind kind) {
        if (!INITIAL_KINDS.contains(kind)) {
            throw new IllegalStateException("Unsupported initial ticket status kind: " + kind);
        }
        TicketStatusDefinition status = requireByKind(kind);
        ticket.setStatusId(status.getId());
        ticket.setStatusKind(status.getKind());
        log.debug("Applied initial status {} (id={}) to new ticket", kind, status.getId());
    }

    /**
     * Initial status for a manually (admin) created ticket: the chosen status, or the first custom
     * status when none is supplied. Any custom status is allowed, plus the TECH_REQUIRED system
     * status so a technician can file a ticket straight into the Tech Required queue. The remaining
     * system statuses stay off limits — AI_ASSISTANCE is reserved for the AI assistant, and
     * RESOLVED/ARCHIVED are outcomes a ticket has to be transitioned into.
     */
    public void applyManualInitialStatus(Ticket ticket, String requestedStatusId) {
        TicketStatusDefinition target = hasText(requestedStatusId)
                ? requireManuallyCreatableStatus(requestedStatusId)
                : firstCustomStatus();
        ticket.setStatusId(target.getId());
        ticket.setStatusKind(target.getKind());
        log.debug("Applied manual initial status {} (id={}) to new ticket", target.getName(), target.getId());
    }

    public void applySystemInitialStatus(Ticket ticket, String statusId) {
        TicketStatusDefinition target = Optional.ofNullable(statusId)
                .filter(StringUtils::hasText)
                .flatMap(statusRepository::findById)
                .filter(status -> MANUALLY_CREATABLE_KINDS.contains(status.getKind()))
                .orElseGet(() -> requireByKind(TicketStatusKind.TECH_REQUIRED));
        ticket.setStatusId(target.getId());
        ticket.setStatusKind(target.getKind());
        log.debug("Applied system initial status {} (id={}) to new ticket", target.getName(), target.getId());
    }

    private TicketStatusDefinition requireManuallyCreatableStatus(String statusId) {
        TicketStatusDefinition status = statusRepository.findById(statusId)
                .orElseThrow(() -> new TicketStatusNotFoundException(statusId));
        if (!MANUALLY_CREATABLE_KINDS.contains(status.getKind())) {
            throw new ValidationException(
                    "Tickets cannot be created in the \"" + status.getName() + "\" status");
        }
        return status;
    }

    private TicketStatusDefinition firstCustomStatus() {
        return statusRepository.findByKindOrderByPositionAsc(TicketStatusKind.CUSTOM).stream()
                .findFirst()
                .orElseThrow(() -> new NotFoundException(ErrorCode.TICKET_STATUS_NOT_FOUND,
                        "No custom ticket status configured for this tenant"));
    }

    private TicketStatusDefinition requireByKind(TicketStatusKind kind) {
        return statusRepository.findByKind(kind)
                .orElseThrow(() -> new InternalException(
                        "System ticket status " + kind + " is not seeded for this tenant"));
    }

    @Transactional
    @Audited(action = TICKET_ARCHIVE, compare = false, condition = "!#result.isEmpty()", details = "ticketIds=#result")
    public List<String> archiveResolvedTickets(AuthPrincipal principal, TicketFilterInput filterInput) {
        validateAdminAccess(principal);
        TicketStatusDefinition resolved = requireByKind(TicketStatusKind.RESOLVED);
        TicketStatusDefinition archived = requireByKind(TicketStatusKind.ARCHIVED);

        String resolvedId = resolved.getId();
        TicketQueryFilter queryFilter = buildArchiveFilter(resolvedId, filterInput);
        List<String> restrictToTicketIds = ticketIdsForFilter.resolve(principal, filterInput);

        Query query = ticketRepository.buildTicketQuery(queryFilter, null, restrictToTicketIds, null);
        CursorPosition fromTheStart = new CursorPosition.None();
        List<Ticket> resolvedTickets = ticketRepository.findTicketsWithCursor(query, fromTheStart, false, 0, "order", "ASC");

        List<Ticket> archivedTickets = resolvedTickets.stream()
                .map(ticket -> ticketRepository.moveFromStatus(ticket.getId(), resolvedId, archived.getId(), archived.getKind()))
                .flatMap(Optional::stream)
                .toList();
        log.info("Archived {} of {} resolved tickets (lifecycle)", archivedTickets.size(), resolvedTickets.size());
        auditRecorder.recordAllWithoutLoadingTargets(archivedTickets.stream()
                .map(ticket -> statusChangeEventOf(ticket, archived))
                .toList());
        List<String> archivedIds = archivedTickets.stream().map(Ticket::getId).toList();
        listeners.forEach(listener -> listener.onTicketsArchived(archivedIds, principal));
        return archivedIds;
    }

    private static AuditEntry statusChangeEventOf(Ticket ticket, TicketStatusDefinition archived) {
        return AuditEntry.builder()
                .action(TICKET_STATUS_CHANGE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(ticket.getId())
                .targetName(OssAuditTargets.ticketName(ticket))
                .organizationId(ticket.getOrganizationId())
                .deviceId(ticket.getDeviceId())
                .changes(Map.of("statusId", new AuditChange(ticket.getStatusId(), archived.getId()),
                        "statusKind", new AuditChange(kindName(ticket.getStatusKind()), kindName(archived.getKind()))))
                .build();
    }

    private static String kindName(TicketStatusKind kind) {
        return kind == null ? null : kind.name();
    }

    @Transactional
    public Ticket reorderTicket(AuthPrincipal principal, @Valid ReorderTicketInput input) {
        validateAdminAccess(principal);
        Ticket ticket = ticketRepository.findById(input.getId())
                .orElseThrow(() -> new TicketNotFoundException(input.getId()));

        String targetStatusId = hasText(input.getStatusId()) ? input.getStatusId() : ticket.getStatusId();
        if (!targetStatusId.equals(ticket.getStatusId())) {
            TransitionTicketInput transitionInput = TransitionTicketInput.builder()
                    .ticketId(ticket.getId())
                    .toStatusId(targetStatusId)
                    .reason("Reorder across columns")
                    .build();
            doTransition(principal, transitionInput, TransitionSource.MANUAL);
            ticket = ticketRepository.findById(input.getId())
                    .orElseThrow(() -> new TicketNotFoundException(input.getId()));
        }

        String newOrder = computeRankBetween(input.getAfterTicketId(), input.getBeforeTicketId(), targetStatusId);
        ticket.setOrder(newOrder);
        Ticket saved = ticketRepository.save(ticket);
        log.info("Reordered ticket {} in column {} to order {}", saved.getId(), targetStatusId, newOrder);
        return saved;
    }

    public String computeRankAtTop(String statusId) {
        return ticketRepository.findFirstInColumnByStatusId(statusId, tenantIdProvider.getTenantId())
                .map(this::parseOrder)
                .map(LexoRank::genPrev)
                .orElseGet(LexoRank::middle)
                .format();
    }

    public String computeRankBetween(String afterTicketId, String beforeTicketId, String targetStatusId) {
        if (areBothNeighborsAbsent(afterTicketId, beforeTicketId)) {
            throw new ValidationException("afterTicketId or beforeTicketId must be specified");
        }

        if (areBothNeighborsPresent(afterTicketId, beforeTicketId)) {
            LexoRank lower = loadRank(afterTicketId, targetStatusId);
            LexoRank upper = loadRank(beforeTicketId, targetStatusId);
            return lower.between(upper).format();
        }

        if (afterTicketId != null) {
            LexoRank anchor = loadRank(afterTicketId, targetStatusId);
            return rankAfterAnchor(anchor, targetStatusId);
        }

        LexoRank anchor = loadRank(beforeTicketId, targetStatusId);
        return rankBeforeAnchor(anchor, targetStatusId);
    }

    private String rankAfterAnchor(LexoRank anchor, String statusId) {
        return findRankAfter(statusId, anchor)
                .map(anchor::between)
                .orElseGet(anchor::genNext)
                .format();
    }

    private String rankBeforeAnchor(LexoRank anchor, String statusId) {
        return findRankBefore(statusId, anchor)
                .map(anchor::between)
                .orElseGet(anchor::genPrev)
                .format();
    }

    private boolean areBothNeighborsAbsent(String afterTicketId, String beforeTicketId) {
        return afterTicketId == null && beforeTicketId == null;
    }

    private boolean areBothNeighborsPresent(String afterTicketId, String beforeTicketId) {
        return afterTicketId != null && beforeTicketId != null;
    }

    private Optional<LexoRank> findRankAfter(String statusId, LexoRank anchor) {
        return ticketRepository.findFirstAfterByStatusId(statusId, anchor.format(), tenantIdProvider.getTenantId()).map(this::parseOrder);
    }

    private Optional<LexoRank> findRankBefore(String statusId, LexoRank anchor) {
        return ticketRepository.findFirstBeforeByStatusId(statusId, anchor.format(), tenantIdProvider.getTenantId()).map(this::parseOrder);
    }

    private LexoRank loadRank(String ticketId, String expectedStatusId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new TicketNotFoundException(ticketId));
        if (isWrongStatus(ticket, expectedStatusId)) {
            throw new ConflictException(
                    "Neighbor " + ticketId + " is in statusId " + ticket.getStatusId()
                            + ", expected " + expectedStatusId);
        }
        return parseOrder(ticket);
    }

    private boolean isWrongStatus(Ticket ticket, String expectedStatusId) {
        return !expectedStatusId.equals(ticket.getStatusId());
    }

    private LexoRank parseOrder(Ticket ticket) {
        String order = ticket.getOrder();
        if (order == null) {
            throw new InternalException("Ticket " + ticket.getId() + " has no order");
        }
        return LexoRank.parse(order);
    }

    private TransitionContext loadContext(String ticketId) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new TicketNotFoundException(ticketId));
        TicketStatusDefinition currentStatus = statusRepository
                .findById(ticket.getStatusId())
                .orElseThrow(() -> new InternalException(
                        "Ticket " + ticketId + " has unknown statusId: " + ticket.getStatusId()));
        return new TransitionContext(ticket, currentStatus);
    }

    private void applyTransition(Ticket ticket, TicketStatusDefinition to) {
        ticket.setStatusId(to.getId());
        ticket.setStatusKind(to.getKind());
        if (isResolved(to)) {
            ticket.setResolvedAt(Instant.now());
        }
    }

    /**
     * Writes down who resolved the ticket — the assistant or a technician — so the record still
     * says it later, when the chat is long gone.
     */
    private void stampResolverIfResolved(Ticket ticket, TicketStatusDefinition target, AuthPrincipal principal) {
        if (!isResolved(target)) {
            return;
        }
        ticketResolverStamp.stamp(ticket, principal);
    }

    private boolean isResolved(TicketStatusDefinition status) {
        return status.getKind() == RESOLVED;
    }

    private boolean isSameStatus(TicketStatusDefinition from, TicketStatusDefinition to) {
        return from.getId() != null && from.getId().equals(to.getId());
    }

    /**
     * AI Handling belongs to the assistant: only automated flows (client reopen, escalation
     * plumbing) may move a ticket there — an admin/API transition gets the standard invalid-
     * transition error carrying the statuses that are actually allowed.
     */
    private void validateManualTransition(Ticket ticket, TicketStatusDefinition target, TransitionSource source) {
        if (source != TransitionSource.MANUAL || target.getKind() != AI_ASSISTANCE) {
            return;
        }
        List<String> allowedStatusIds = transitionPolicy.allowedNext(ticket).stream()
                .map(TicketStatusDefinition::getId)
                .toList();
        throw new InvalidTicketTransitionException(ticket.getStatusKind(), target.getKind(), allowedStatusIds);
    }

    private TicketQueryFilter buildArchiveFilter(String resolvedStatusId, TicketFilterInput filterInput) {
        TicketQueryFilter queryFilter = ticketQueryFilterMapper.toQueryFilter(filterInput);
        List<String> resolvedOnly = List.of(resolvedStatusId);
        queryFilter.setStatusIds(resolvedOnly);
        return queryFilter;
    }

    @Builder
    private record TransitionContext(Ticket ticket, TicketStatusDefinition currentStatus) {
    }

    private enum TransitionSource {
        MANUAL,
        AUTOMATED
    }
}
