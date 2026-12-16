package com.openframe.api.service;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.assignment.AssignmentTarget;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.assignment.ItemAssignmentRepository;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.LINK_CREATE;
import static com.openframe.data.document.audit.AuditAction.LINK_DELETE;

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
    private final AuditedMethodRunner auditedMethodRunner;

    public Map<AssignmentTargetType, Long> countAssignmentsByTargetType(String itemId) {
        return repository.countByItemIdGroupedByTargetType(itemId);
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
        long totalFilteredCount = repository.countAssignments(itemId, targetType, search);

        List<ItemAssignment> fetched = repository.findAssignmentsWithCursor(
                itemId, targetType, search, sortField, sortDirection.name(),
                position, normalizedPagination.isBackward(), limit + 1);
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

    @Transactional
    public ItemAssignment assignItem(String itemId, AssignmentItemType itemType,
                                      AssignmentTargetType targetType, String targetId) {
        return repository.findByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId)
                .orElseGet(() -> {
                    String displayName = resolveDisplayName(targetType, targetId);
                    AuditCall auditCall = auditCallOfAssignment(LINK_CREATE, itemType, itemId, targetType, targetId,
                            displayName);
                    return auditedMethodRunner.run(auditCall,
                            () -> createAssignment(itemId, itemType, targetType, targetId, displayName));
                });
    }

    private static AuditCall auditCallOfAssignment(AuditAction action, AssignmentItemType itemType, String itemId,
                                                   AssignmentTargetType targetType, String targetId,
                                                   String targetName) {
        Map<String, Object> details = Map.of("targetType", auditTypeOf(targetType),
                "targetIds", List.of(targetId), "targetNames", List.of(targetName));
        String linkedOrganizationId = targetType == AssignmentTargetType.ORGANIZATION ? targetId : null;
        String linkedDeviceId = targetType == AssignmentTargetType.DEVICE ? targetId : null;
        return AuditCall.of(action, auditTypeOf(itemType), itemId, details)
                .withCompare(false)
                .withIgnoresTargetOrganizationAndDevice(linkedOrganizationId != null || linkedDeviceId != null)
                .withOrganizationIdOf(_ -> linkedOrganizationId)
                .withDeviceIdOf(_ -> linkedDeviceId);
    }

    private static AuditTargetType auditTypeOf(AssignmentTargetType targetType) {
        return switch (targetType) {
            case ORGANIZATION -> AuditTargetType.ORGANIZATION;
            case DEVICE -> AuditTargetType.DEVICE;
            case TICKET -> AuditTargetType.TICKET;
            case KNOWLEDGE_ARTICLE -> AuditTargetType.KB_ARTICLE;
        };
    }

    private static AuditTargetType auditTypeOf(AssignmentItemType itemType) {
        return switch (itemType) {
            case TICKET -> AuditTargetType.TICKET;
            case INSIGHT -> AuditTargetType.INSIGHT;
            case INSIGHT_GROUP -> AuditTargetType.INSIGHT_GROUP;
            case KNOWLEDGE_ARTICLE -> AuditTargetType.KB_ARTICLE;
        };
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

    @Transactional
    public void unassignItem(String itemId, AssignmentTargetType targetType, String targetId) {
        log.info("Unassigning {}:{} from item {}", targetType, targetId, itemId);
        repository.findByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId).ifPresent(this::unlink);
    }

    private void unlink(ItemAssignment assignment) {
        String itemId = assignment.getItemId();
        AssignmentTargetType targetType = assignment.getTargetType();
        String targetId = assignment.getTargetId();
        AuditCall auditCall = auditCallOfAssignment(LINK_DELETE, assignment.getItemType(), itemId, targetType, targetId,
                assignment.getDisplayName());
        auditedMethodRunner.runWithoutResult(auditCall,
                () -> repository.deleteByItemIdAndTargetTypeAndTargetId(itemId, targetType, targetId));
    }

    /**
     * Makes the item's assignments of one target type exactly {@code targetIds}: assigns the missing
     * ones, unassigns the rest and leaves the ones already there alone.
     */
    @Transactional
    public void replaceAssignments(String itemId, AssignmentItemType itemType,
                                   AssignmentTargetType targetType, List<String> targetIds) {
        Set<String> wanted = new LinkedHashSet<>(targetIds);
        Set<String> current = repository.findByItemIdAndTargetType(itemId, targetType).stream()
                .map(ItemAssignment::getTargetId)
                .collect(Collectors.toSet());

        current.stream()
                .filter(targetId -> !wanted.contains(targetId))
                .forEach(targetId -> unassignItem(itemId, targetType, targetId));
        wanted.stream()
                .filter(targetId -> !current.contains(targetId))
                .forEach(targetId -> assignIfAbsent(itemId, itemType, targetType, targetId));
    }

    /**
     * assignItem answers the existing row when the target was assigned in between; it only
     * throws when that row is gone again by the time it is read, which here means an unassign
     * raced too. The wanted state is "assigned", and the next save will see it; not a failure.
     */
    private void assignIfAbsent(String itemId, AssignmentItemType itemType,
                                AssignmentTargetType targetType, String targetId) {
        try {
            assignItem(itemId, itemType, targetType, targetId);
        } catch (DuplicateKeyException assignedAndUnassignedMeanwhile) {
            log.debug("{}:{} was assigned to item {} and unassigned again meanwhile", targetType, targetId, itemId);
        }
    }

    @Transactional
    public void unassignAllByType(String itemId, AssignmentTargetType targetType) {
        log.info("Unassigning all {} from item {}", targetType, itemId);
        repository.findByItemIdAndTargetType(itemId, targetType).forEach(this::unlink);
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
