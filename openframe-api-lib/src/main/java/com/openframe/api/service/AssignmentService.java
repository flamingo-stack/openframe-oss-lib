package com.openframe.api.service;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.assignment.AssignmentTarget;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.repository.assignment.ItemAssignmentRepository;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AssignmentService {

    private final ItemAssignmentRepository repository;
    private final OrganizationRepository organizationRepository;
    private final MachineRepository machineRepository;
    private final TicketRepository ticketRepository;
    private final KnowledgeBaseItemRepository knowledgeBaseItemRepository;
    private final ApiAudit apiAudit;

    /**
     * The item's links per target type; for a caller limited to some customers, without the links whose target is
     * outside their customers, and without a type left with none.
     */
    public Map<AssignmentTargetType, Long> countAssignmentsByTargetType(String itemId) {
        Map<AssignmentTargetType, Long> counts = repository.countByItemIdGroupedByTargetType(itemId);
        if (CallerCustomers.restriction().isEmpty()) {
            return counts;
        }
        Map<AssignmentTargetType, Long> visible = new EnumMap<>(AssignmentTargetType.class);
        for (Map.Entry<AssignmentTargetType, Long> typeCount : counts.entrySet()) {
            AssignmentTargetType targetType = typeCount.getKey();
            long left = typeCount.getValue() - outsideTargetIds(itemId, targetType).size();
            if (left > 0) {
                visible.put(targetType, left);
            }
        }
        return visible;
    }

    public CountedGenericQueryResult<ItemAssignment> queryAssignments(
            String itemId, AssignmentTargetType targetType,
            CursorPaginationCriteria paginationCriteria, String search, SortInput sort) {
        log.debug("Querying assignments for item {} type {} search {} sort {} pagination {}",
                itemId, targetType, search, sort, paginationCriteria);

        CursorPaginationCriteria normalizedPagination = paginationCriteria.normalize();

        String sortField = validateSortField(sort != null ? sort.getField() : null);
        SortDirection sortDirection = (sort != null && sort.getDirection() != null)
                ? sort.getDirection() : SortDirection.DESC;

        int limit = normalizedPagination.getLimit();
        CursorPosition position = KeysetCursor.parseDecoded(normalizedPagination.getCursor());
        Set<String> outside = outsideTargetIds(itemId, targetType);
        long totalFilteredCount = outside.isEmpty()
                ? repository.countAssignments(itemId, targetType, search)
                : repository.countAssignments(itemId, targetType, outside, search);

        List<ItemAssignment> fetched = outside.isEmpty()
                ? repository.findAssignmentsWithCursor(itemId, targetType, search, sortField, sortDirection.name(),
                        position, normalizedPagination.isBackward(), limit + 1)
                : repository.findAssignmentsWithCursor(itemId, targetType, outside, search, sortField,
                        sortDirection.name(), position, normalizedPagination.isBackward(), limit + 1);
        CursorPage<ItemAssignment> page = CursorPage.assemble(fetched, normalizedPagination);

        PageInfo pageInfo = buildPageInfo(page, sortField, sortDirection.name());

        return CountedGenericQueryResult.<ItemAssignment>builder()
                .items(page.items())
                .pageInfo(pageInfo)
                .filteredCount((int) totalFilteredCount)
                .build();
    }

    private PageInfo buildPageInfo(CursorPage<ItemAssignment> page, String sortField, String sortDirection) {
        List<ItemAssignment> pageItems = page.items();
        String startCursor = pageItems.isEmpty() ? null : pageCursor(pageItems.getFirst(), sortField, sortDirection);
        String endCursor = pageItems.isEmpty() ? null : pageCursor(pageItems.getLast(), sortField, sortDirection);

        return PageInfo.builder()
                .hasNextPage(page.hasNextPage())
                .hasPreviousPage(page.hasPreviousPage())
                .startCursor(startCursor)
                .endCursor(endCursor)
                .build();
    }

    private String pageCursor(ItemAssignment assignment, String sortField, String sortDirection) {
        KeysetCursor cursor = repository.keysetCursor(assignment, sortField, sortDirection);
        return cursor.encode();
    }

    private String validateSortField(String field) {
        if (field == null || field.trim().isEmpty()) {
            return repository.getDefaultSortField();
        }
        String trimmedField = field.trim();
        if (!repository.isSortableField(trimmedField)) {
            log.warn("Invalid sort field requested for assignments: {}, using default", field);
            return repository.getDefaultSortField();
        }
        return trimmedField;
    }

    public List<String> findAssignedTargetIds(String itemId, AssignmentTargetType targetType) {
        return repository.findByItemIdAndTargetType(itemId, targetType).stream()
                .map(ItemAssignment::getTargetId)
                .toList();
    }

    public List<String> findAssignedItemIds(AssignmentItemType itemType, AssignmentTarget target) {
        if (!target.resolvable()) {
            return List.of();
        }
        return repository.findItemIdsByTarget(itemType, target.targetType(), target.targetId());
    }

    /**
     * Links {@code targetId} to the item. A caller limited to some customers cannot link a target outside them: a
     * customer not theirs, or a device or ticket of such a customer, answers "not found", as reading it does.
     */
    @Transactional
    public ItemAssignment assignItem(String itemId, AssignmentItemType itemType,
                                      AssignmentTargetType targetType, String targetId) {
        requireVisibleTargets(targetType, List.of(targetId));
        return link(itemId, itemType, targetType, targetId);
    }

    private ItemAssignment link(String itemId, AssignmentItemType itemType,
                                AssignmentTargetType targetType, String targetId) {
        return repository.findByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId)
                .orElseGet(() -> {
                    String displayName = resolveDisplayName(targetType, targetId);
                    return apiAudit.assignItem(itemType, itemId, targetType, targetId, displayName,
                            () -> createAssignment(itemId, itemType, targetType, targetId, displayName));
                });
    }

    private ItemAssignment createAssignment(String itemId, AssignmentItemType itemType,
                                            AssignmentTargetType targetType, String targetId, String displayName) {
        log.info("Assigning {}:{} ({}) to {} {}", targetType, targetId, displayName, itemType, itemId);
        ItemAssignment assignment = ItemAssignment.builder()
                .itemId(itemId)
                .itemType(itemType)
                .targetType(targetType)
                .targetId(targetId)
                .displayName(displayName)
                .build();
        try {
            return repository.save(assignment);
        } catch (DuplicateKeyException alreadyAssigned) {
            log.debug("{}:{} is already assigned to item {}", targetType, targetId, itemId);
            return repository.findByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId)
                    .orElseThrow(() -> alreadyAssigned);
        }
    }

    /** Unlinks {@code targetId} from the item; a target outside a limited caller's customers is not found. */
    @Transactional
    public void unassignItem(String itemId, AssignmentTargetType targetType, String targetId) {
        requireVisibleTargets(targetType, List.of(targetId));
        unlinkTarget(itemId, targetType, targetId);
    }

    private void unlinkTarget(String itemId, AssignmentTargetType targetType, String targetId) {
        log.info("Unassigning {}:{} from item {}", targetType, targetId, itemId);
        repository.findByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId).ifPresent(this::unlink);
    }

    private void unlink(ItemAssignment assignment) {
        String itemId = assignment.getItemId();
        AssignmentTargetType targetType = assignment.getTargetType();
        String targetId = assignment.getTargetId();
        apiAudit.unassignItem(assignment.getItemType(), itemId, targetType, targetId, assignment.getDisplayName(),
                () -> repository.deleteByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId));
    }

    /**
     * Makes the item's assignments of one target type exactly {@code targetIds}: assigns the missing
     * ones, unassigns the rest and leaves the ones already there alone. A caller limited to some customers
     * cannot see, and so cannot send, links to a target outside their customers: those are kept, and a new link to
     * such a target is refused before any change.
     */
    @Transactional
    public void replaceAssignments(String itemId, AssignmentItemType itemType,
                                   AssignmentTargetType targetType, List<String> targetIds) {
        Set<String> wanted = new LinkedHashSet<>(targetIds);
        Set<String> current = repository.findByItemIdAndTargetType(itemId, targetType).stream()
                .map(ItemAssignment::getTargetId)
                .collect(Collectors.toSet());
        requireVisibleTargets(targetType, wanted.stream().filter(targetId -> !current.contains(targetId)).toList());
        Set<String> outside = outsideTargets(targetType, current);

        current.stream()
                .filter(targetId -> !wanted.contains(targetId))
                .filter(targetId -> !outside.contains(targetId))
                .forEach(targetId -> unlinkTarget(itemId, targetType, targetId));
        wanted.stream()
                .filter(targetId -> !current.contains(targetId))
                .forEach(targetId -> assignIfAbsent(itemId, itemType, targetType, targetId));
    }

    /**
     * link answers the existing row when the target was assigned in between; it only
     * throws when that row is gone again by the time it is read, which here means an unassign
     * raced too. The wanted state is "assigned", and the next save will see it; not a failure.
     */
    private void assignIfAbsent(String itemId, AssignmentItemType itemType,
                                AssignmentTargetType targetType, String targetId) {
        try {
            link(itemId, itemType, targetType, targetId);
        } catch (DuplicateKeyException assignedAndUnassignedMeanwhile) {
            log.debug("{}:{} was assigned to item {} and unassigned again meanwhile", targetType, targetId, itemId);
        }
    }

    /** Unlinks every target of one type, except, for a caller limited to some customers, those outside them. */
    @Transactional
    public void unassignAllByType(String itemId, AssignmentTargetType targetType) {
        log.info("Unassigning all {} from item {}", targetType, itemId);
        List<ItemAssignment> links = repository.findByItemIdAndTargetType(itemId, targetType);
        Set<String> outside = outsideTargets(targetType, links.stream().map(ItemAssignment::getTargetId).toList());
        links.stream()
                .filter(link -> !outside.contains(link.getTargetId()))
                .forEach(this::unlink);
    }

    /**
     * Refuses, as "not found", when one of {@code targetIds} exists but is outside the customers of a caller limited
     * to some: the check every link write makes before its first change. A target that does not exist is not refused
     * here, as before. A caller with every customer is not checked.
     *
     * @throws RuntimeException the "not found" of the target's type ({@code ORGANIZATION_NOT_FOUND},
     *                          {@code DEVICE_NOT_FOUND} or {@code TICKET_NOT_FOUND}) naming the first such target
     */
    public void requireVisibleTargets(AssignmentTargetType targetType, Collection<String> targetIds) {
        if (targetIds == null) {
            return;
        }
        Set<String> outside = outsideTargets(targetType, targetIds);
        targetIds.stream()
                .filter(outside::contains)
                .findFirst()
                .ifPresent(targetId -> {
                    throw targetNotFound(targetType, targetId);
                });
    }

    /**
     * {@link #requireVisibleTargets} for the customer, device and ticket lists of one save (an article's or a
     * ticket's), checked before its first write; articles are tenant-wide, so never outside.
     */
    public void requireVisibleTargets(Collection<String> organizationIds, Collection<String> deviceIds,
                                      Collection<String> ticketIds) {
        requireVisibleTargets(AssignmentTargetType.ORGANIZATION, organizationIds);
        requireVisibleTargets(AssignmentTargetType.DEVICE, deviceIds);
        requireVisibleTargets(AssignmentTargetType.TICKET, ticketIds);
    }

    private static RuntimeException targetNotFound(AssignmentTargetType targetType, String targetId) {
        return switch (targetType) {
            case ORGANIZATION -> new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND,
                    "Organization not found with id: " + targetId);
            case DEVICE -> new DeviceNotFoundException("Device not found: " + targetId);
            case TICKET -> new TicketNotFoundException(targetId);
            case KNOWLEDGE_ARTICLE -> new NotFoundException(ErrorCode.KNOWLEDGE_BASE_ITEM_NOT_FOUND,
                    "Knowledge base item not found: " + targetId);
        };
    }

    /** The item's link targets of one type that the caller cannot see; empty for a caller with every customer. */
    private Set<String> outsideTargetIds(String itemId, AssignmentTargetType targetType) {
        if (CallerCustomers.restriction().isEmpty()) {
            return Set.of();
        }
        List<String> targetIds = repository.findByItemIdAndTargetType(itemId, targetType).stream()
                .map(ItemAssignment::getTargetId)
                .toList();
        return outsideTargets(targetType, targetIds);
    }

    /**
     * Of {@code targetIds}, the ones that exist but that the caller cannot see: a customer not theirs, or a device or
     * ticket the customer scope hides from them. Articles are tenant-wide, and a target that no longer exists is
     * nobody's, so neither is ever outside. Empty for a caller with every customer.
     */
    private Set<String> outsideTargets(AssignmentTargetType targetType, Collection<String> targetIds) {
        if (CallerCustomers.restriction().isEmpty() || targetIds.isEmpty()) {
            return Set.of();
        }
        return switch (targetType) {
            case ORGANIZATION -> existingOutside(() -> organizationIds(targetIds));
            case DEVICE -> existingOutside(() -> machineIds(targetIds));
            case TICKET -> existingOutside(() -> ticketIds(targetIds));
            case KNOWLEDGE_ARTICLE -> Set.of();
        };
    }

    /** The ids {@code lookup} finds when read as the system but not when read as the caller. */
    private static Set<String> existingOutside(Supplier<Set<String>> lookup) {
        Set<String> outside = new HashSet<>(CallerCustomers.asSystem(lookup));
        outside.removeAll(lookup.get());
        return outside;
    }

    private Set<String> organizationIds(Collection<String> organizationIds) {
        return organizationRepository.findByOrganizationIdIn(Set.copyOf(organizationIds)).stream()
                .map(Organization::getOrganizationId)
                .collect(Collectors.toSet());
    }

    private Set<String> machineIds(Collection<String> machineIds) {
        return machineRepository.findByMachineIdIn(machineIds).stream()
                .map(Machine::getMachineId)
                .collect(Collectors.toSet());
    }

    private Set<String> ticketIds(Collection<String> ticketIds) {
        return StreamSupport.stream(ticketRepository.findAllById(ticketIds).spliterator(), false)
                .map(Ticket::getId)
                .collect(Collectors.toSet());
    }

    private String resolveDisplayName(AssignmentTargetType type, String targetId) {
        return switch (type) {
            case ORGANIZATION -> organizationRepository.findByOrganizationId(targetId)
                    .map(Organization::getName).orElse(targetId);
            case DEVICE -> machineRepository.findByMachineId(targetId)
                    .map(m -> ObjectUtils.firstNonNull(m.getHostname(), m.getDisplayName()))
                    .orElse(targetId);
            case TICKET -> ticketRepository.findById(targetId)
                    .map(t -> t.getTitle() == null
                            ? String.valueOf(t.getTicketNumber())
                            : t.getTicketNumber() + " - " + t.getTitle())
                    .orElse(targetId);
            case KNOWLEDGE_ARTICLE -> knowledgeBaseItemRepository.findById(targetId)
                    .map(KnowledgeBaseItem::getName).orElse(targetId);
        };
    }
}
