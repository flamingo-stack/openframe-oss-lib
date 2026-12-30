package com.openframe.api.service;

import com.openframe.api.dto.device.DeviceFilterOption;
import com.openframe.api.dto.device.MachineTag;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.TAG_DELETE;
import static com.openframe.data.document.audit.AuditAction.TAG_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.COLOR;
import static com.openframe.data.document.audit.AuditDetailKey.DESCRIPTION;
import static com.openframe.data.document.audit.AuditDetailKey.ENTITY_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.KEY;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED_ASSIGNMENTS;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TagService {

    private final TagRepository tagRepository;
    private final TagAssignmentRepository tagAssignmentRepository;
    private final ApiAudit apiAudit;
    private final KnowledgeBaseItemRepository knowledgeBaseItemRepository;
    private final MachineRepository machineRepository;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    /**
     * The tag with the given id. A person limited to some customers gets the values of a device tag used on the
     * devices they can see, as in the tag lists.
     */
    public Optional<Tag> findById(String id) {
        return tagRepository.findById(id).map(this::withValuesOnVisibleDevicesIfDeviceTag);
    }

    /**
     * List all device tags available across the tenant. A person limited to some customers gets the values used on
     * the devices they can see.
     */
    public List<Tag> listTags() {
        log.debug("Listing device tags (tenant-wide)");
        return withValuesOnVisibleDevices(tagRepository.findByEntityType(TagEntityType.DEVICE));
    }

    /**
     * List all tags for a given entity type (tenant-wide). A person limited to some customers gets the values of a
     * device tag used on the devices they can see.
     */
    public List<Tag> findByEntityType(TagEntityType entityType) {
        log.debug("Listing tags for entity type: {}", entityType);
        List<Tag> tags = tagRepository.findByEntityType(entityType);
        return entityType == TagEntityType.DEVICE ? withValuesOnVisibleDevices(tags) : tags;
    }

    /**
     * Search tag keys for autocomplete with limit, scoped to DEVICE entity type.
     * If search is null or blank, returns all device tags.
     */
    public List<Tag> searchTagKeys(String search, Integer limit) {
        log.debug("Searching device tag keys (tenant-wide): search: {}, limit: {}", search, limit);

        List<Tag> allMatches;
        if (search == null || search.isBlank()) {
            allMatches = tagRepository.findByEntityType(TagEntityType.DEVICE);
        } else {
            allMatches = tagRepository.findByEntityTypeAndKeyContainingIgnoreCase(TagEntityType.DEVICE, search);
        }

        return withValuesOnVisibleDevices(allMatches.stream()
                .limit(normalizeLimit(limit))
                .toList());
    }

    /**
     * Search tag values for autocomplete with limit, scoped to DEVICE entity type.
     * If search is null or blank, returns all values for the tag key.
     */
    public List<String> searchTagValues(String tagKey, String search, Integer limit) {
        log.debug("Searching device tag values (tenant-wide): key: {}, search: {}, limit: {}",
                tagKey, search, limit);

        Tag tag = tagRepository.findValuesByKeyAndEntityType(tagKey, TagEntityType.DEVICE);
        if (tag == null || tag.getValues() == null || tag.getValues().isEmpty()) {
            return List.of();
        }
        List<String> values = CallerCustomers.restriction().isEmpty() ? tag.getValues() : valuesOnVisibleDevices(tag);

        List<String> allMatches;
        if (search == null || search.isBlank()) {
            allMatches = values;
        } else {
            String lowerSearch = search.toLowerCase();
            allMatches = values.stream()
                    .filter(v -> v.toLowerCase().contains(lowerSearch))
                    .toList();
        }

        return allMatches.stream()
                .limit(normalizeLimit(limit))
                .toList();
    }

    public Tag requireTag(String tagId) {
        return tagRepository.findById(tagId)
                .orElseThrow(() -> new NotFoundException(ErrorCode.TAG_NOT_FOUND, "Tag not found: " + tagId));
    }

    private int normalizeLimit(Integer limit) {
        if (limit == null || limit < 1) return DEFAULT_LIMIT;
        return Math.min(limit, MAX_LIMIT);
    }

    /**
     * Get all distinct values for a specific tag key with device counts.
     * Used to populate the "Select Tag Value" dropdown in the filter UI.
     */
    public List<DeviceFilterOption> getTagValueOptions(String tagKey) {
        log.debug("Getting tag value options for key: {}", tagKey);

        List<Tag> tags = tagRepository.findByKeyInAndEntityType(List.of(tagKey), TagEntityType.DEVICE);
        if (tags.isEmpty()) {
            return List.of();
        }

        List<String> tagIds = tags.stream().map(Tag::getId).toList();

        List<TagAssignment> tagAssignments = onVisibleDevices(tagAssignmentRepository
                .findByTagIdInAndEntityType(tagIds, TagEntityType.DEVICE));

        Map<String, Integer> valueCounts = new LinkedHashMap<>();
        for (TagAssignment assignment : tagAssignments) {
            if (assignment.getValues() != null) {
                for (String value : assignment.getValues()) {
                    valueCounts.merge(value, 1, Integer::sum);
                }
            }
        }

        return valueCounts.entrySet().stream()
                .map(entry -> DeviceFilterOption.builder()
                        .value(entry.getKey())
                        .label(entry.getKey())
                        .count(entry.getValue())
                        .build())
                .sorted(Comparator.comparing(DeviceFilterOption::getValue))
                .toList();
    }

    /**
     * Get tags for multiple machines (batch loading).
     * Returns Tag objects enriched with per-device values from TagAssignment.
     */
    public List<List<Tag>> getTagsForMachines(List<String> machineIds) {
        log.debug("Getting tags for {} machines", machineIds.size());
        return loadPerMachine(machineIds, UnaryOperator.identity(), this::buildTag);
    }

    // One node per assignment: the assignment's own id and values, the stored Tag under it (for a person limited to
    // some customers, with the values used on the devices they can see), so clients caching by id never merge two
    // devices sharing a tag.
    public List<List<MachineTag>> getTagAssignmentsForMachines(List<String> machineIds) {
        log.debug("Getting tag assignments for {} machines", machineIds.size());
        return loadPerMachine(machineIds, this::withValuesOnVisibleDevices, this::buildMachineTag);
    }

    public List<MachineTag> getMachineTagsByIds(List<String> assignmentIds) {
        log.debug("Getting {} device tag assignments by id", assignmentIds.size());
        List<TagAssignment> assignments = onVisibleDevices(tagAssignmentRepository
                .findByIdInAndEntityType(assignmentIds, TagEntityType.DEVICE));
        if (assignments.isEmpty()) {
            return List.of();
        }
        Map<String, Tag> tagsById = findTagsOf(assignments, this::withValuesOnVisibleDevices);
        return assignments.stream()
                .map(assignment -> buildMachineTag(assignment, tagsById.get(assignment.getTagId())))
                .filter(Objects::nonNull)
                .toList();
    }

    private <T> List<List<T>> loadPerMachine(List<String> machineIds, UnaryOperator<List<Tag>> tagView,
                                             BiFunction<TagAssignment, Tag, T> mapper) {
        if (machineIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<TagAssignment> allAssignments = tagAssignmentRepository
                .findByEntityIdInAndEntityType(machineIds, TagEntityType.DEVICE);

        if (allAssignments.isEmpty()) {
            return machineIds.stream()
                    .map(id -> new ArrayList<T>())
                    .collect(Collectors.toList());
        }

        Map<String, List<TagAssignment>> assignmentsByEntityId = allAssignments.stream()
                .collect(Collectors.groupingBy(TagAssignment::getEntityId));
        Map<String, Tag> tagsById = findTagsOf(allAssignments, tagView);

        return machineIds.stream()
                .map(machineId -> {
                    List<TagAssignment> assignments = assignmentsByEntityId
                            .getOrDefault(machineId, List.of());
                    return assignments.stream()
                            .map(assignment -> mapper.apply(assignment, tagsById.get(assignment.getTagId())))
                            .filter(Objects::nonNull)
                            .collect(Collectors.toList());
                })
                .collect(Collectors.toList());
    }

    private Map<String, Tag> findTagsOf(List<TagAssignment> assignments, UnaryOperator<List<Tag>> tagView) {
        Set<String> tagIds = assignments.stream()
                .map(TagAssignment::getTagId)
                .collect(Collectors.toSet());
        List<Tag> tags = tagView.apply(tagRepository.findAllById(new ArrayList<>(tagIds)));
        return tags.stream()
                .collect(Collectors.toMap(Tag::getId, tag -> tag));
    }

    /**
     * Get tags for a single machine.
     */
    public List<Tag> getTagsForMachine(String machineId) {
        log.debug("Getting tags for machine: {}", machineId);

        List<TagAssignment> assignments = onVisibleDevices(tagAssignmentRepository
                .findByEntityIdAndEntityType(machineId, TagEntityType.DEVICE));
        if (assignments.isEmpty()) {
            return new ArrayList<>();
        }

        List<String> tagIds = assignments.stream()
                .map(TagAssignment::getTagId)
                .toList();
        List<Tag> tags = tagRepository.findAllById(tagIds);
        Map<String, Tag> tagsById = tags.stream()
                .collect(Collectors.toMap(Tag::getId, tag -> tag));

        return assignments.stream()
                .map(assignment -> buildTag(assignment, tagsById.get(assignment.getTagId())))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    @Transactional
    public Tag createTag(String key, TagEntityType entityType, String description, String color) {
        log.info("Creating tag '{}' with entityType: {}", key, entityType);

        Tag existing = tagRepository.findByKeyAndEntityType(key, entityType);
        if (existing != null) {
            return existing;
        }
        return apiAudit.createTag(key, entityType, description, color,
                () -> saveNewTag(key, entityType, description, color));
    }

    private Tag saveNewTag(String key, TagEntityType entityType, String description, String color) {
        boolean caseVariantExists = tagRepository.existsByKeyIgnoreCaseAndEntityType(key, entityType);
        if (caseVariantExists) {
            throw new ConflictException("Tag with key '" + key + "' already exists");
        }

        Tag tag = Tag.builder()
                .key(key)
                .entityType(entityType)
                .description(description)
                .color(color)
                .createdAt(Instant.now())
                .build();

        return tagRepository.save(tag);
    }

    @Transactional
    @Audited(action = TAG_UPDATE, targetId = "#tagId",
            details = {
                    @AuditDetail(key = ENTITY_TYPE, value = "#result.entityType"),
                    @AuditDetail(key = KEY, value = "#key", onlyWhenNoResult = true),
                    @AuditDetail(key = DESCRIPTION, value = "#description", onlyWhenNoResult = true),
                    @AuditDetail(key = COLOR, value = "#color", onlyWhenNoResult = true)})
    public Tag updateTag(String tagId, String key, String description, String color) {
        CallerCustomers.requireEveryCustomer();
        log.info("Updating tag: {}", tagId);
        Tag tag = requireTag(tagId);
        if (key != null) {
            TagEntityType entityType = tag.getEntityType();
            boolean duplicateExists = tagRepository.existsByKeyIgnoreCaseAndEntityTypeAndIdNot(key, entityType, tagId);
            if (duplicateExists) {
                throw new ConflictException("Tag with key '" + key + "' already exists");
            }
            tag.setKey(key);
        }
        if (description != null) {
            tag.setDescription(description);
        }
        if (color != null) {
            tag.setColor(color);
        }

        return tagRepository.save(tag);
    }

    @Transactional
    @Audited(action = TAG_DELETE, targetId = "#tagId",
            details = {
                    @AuditDetail(key = ENTITY_TYPE, value = "#result.entityType"),
                    @AuditDetail(key = REMOVED_ASSIGNMENTS, value = "#result.removedAssignments")})
    public DeletedTag deleteTag(String tagId) {
        CallerCustomers.requireEveryCustomer();
        log.info("Deleting tag: {}", tagId);
        Tag tag = requireTag(tagId);
        List<String> entityIds = tagAssignmentRepository.findByTagId(tagId).stream()
                .map(TagAssignment::getEntityId)
                .distinct()
                .toList();
        tagAssignmentRepository.deleteByTagId(tagId);
        tagRepository.deleteById(tagId);
        apiAudit.recordTagRemovals(tag, entityIds, knowledgeBaseItemRepository::findAllById);
        log.info("Tag deleted with cascade: {}", tagId);
        return new DeletedTag(tag.getEntityType(), entityIds.size());
    }

    public record DeletedTag(TagEntityType entityType, int removedAssignments) {
    }

    /**
     * The device tag assignments a person limited to some customers may see: those of the devices the customer filter
     * lets them read. Assignments carry no customer of their own; a caller who is not limited gets them all.
     */
    private List<TagAssignment> onVisibleDevices(List<TagAssignment> assignments) {
        if (CallerCustomers.restriction().isEmpty() || assignments.isEmpty()) {
            return assignments;
        }
        Set<String> machineIds = assignments.stream().map(TagAssignment::getEntityId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<String> visible = machineRepository.findByMachineIdIn(machineIds).stream()
                .map(Machine::getMachineId)
                .collect(Collectors.toSet());
        return assignments.stream().filter(assignment -> visible.contains(assignment.getEntityId())).toList();
    }

    /** The values of a device tag key on the devices a person limited to some customers can see, in stored order. */
    private List<String> valuesOnVisibleDevices(Tag tag) {
        Set<String> used = onVisibleDevices(tagAssignmentRepository
                .findByTagIdInAndEntityType(List.of(tag.getId()), TagEntityType.DEVICE)).stream()
                .map(TagAssignment::getValues)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .collect(Collectors.toSet());
        return tag.getValues().stream().filter(used::contains).toList();
    }

    /**
     * The device tags with, for a person limited to some customers, only the values used on the devices they can
     * see (copies; the keys stay tenant-wide). A caller who is not limited gets the tags as stored.
     */
    private List<Tag> withValuesOnVisibleDevices(List<Tag> tags) {
        if (CallerCustomers.restriction().isEmpty() || tags.isEmpty()) {
            return tags;
        }
        List<String> tagIds = tags.stream().map(Tag::getId).toList();
        Map<String, Set<String>> usedValuesByTagId = onVisibleDevices(tagAssignmentRepository
                .findByTagIdInAndEntityType(tagIds, TagEntityType.DEVICE)).stream()
                .filter(assignment -> assignment.getValues() != null)
                .collect(Collectors.groupingBy(TagAssignment::getTagId,
                        Collectors.flatMapping(assignment -> assignment.getValues().stream(), Collectors.toSet())));
        return tags.stream()
                .map(tag -> withValues(tag, usedValuesByTagId.getOrDefault(tag.getId(), Set.of())))
                .toList();
    }

    /**
     * One tag as {@link #withValuesOnVisibleDevices(List)} returns it; a tag of another entity type as stored.
     */
    private Tag withValuesOnVisibleDevicesIfDeviceTag(Tag tag) {
        return tag.getEntityType() == TagEntityType.DEVICE ? withValuesOnVisibleDevices(List.of(tag)).getFirst() : tag;
    }

    private static Tag withValues(Tag tag, Set<String> usedValues) {
        List<String> values = tag.getValues() == null
                ? null
                : tag.getValues().stream().filter(usedValues::contains).toList();
        return Tag.builder()
                .id(tag.getId())
                .tenantId(tag.getTenantId())
                .key(tag.getKey())
                .description(tag.getDescription())
                .color(tag.getColor())
                .values(values)
                .entityType(tag.getEntityType())
                .createdAt(tag.getCreatedAt())
                .createdBy(tag.getCreatedBy())
                .build();
    }

    private MachineTag buildMachineTag(TagAssignment assignment, Tag tag) {
        if (tag == null) {
            log.warn("Tag not found for assignment: {}", assignment.getTagId());
            return null;
        }

        return MachineTag.builder()
                .id(assignment.getId())
                .tag(tag)
                .values(assignment.getValues() != null ? assignment.getValues() : List.of())
                .taggedAt(assignment.getTaggedAt())
                .taggedBy(assignment.getTaggedBy())
                .build();
    }

    private Tag buildTag(TagAssignment assignment, Tag tag) {
        if (tag == null) {
            log.warn("Tag not found for assignment: {}", assignment.getTagId());
            return null;
        }

        return Tag.builder()
                .id(tag.getId())
                .key(tag.getKey())
                .description(tag.getDescription())
                .color(tag.getColor())
                .values(assignment.getValues() != null ? assignment.getValues() : List.of())
                .entityType(tag.getEntityType())
                .createdAt(assignment.getTaggedAt())
                .createdBy(assignment.getTaggedBy())
                .build();
    }
}
