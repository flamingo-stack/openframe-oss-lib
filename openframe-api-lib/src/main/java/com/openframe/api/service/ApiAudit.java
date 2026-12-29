package com.openframe.api.service;

import com.openframe.api.dto.knowledgebase.UpdateArticleCommand;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleScheduleInput;
import com.openframe.api.dto.rmm.software.SoftwarePackageInput;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.dto.rmm.software.SubmitSoftwareBundleInput;
import com.openframe.api.dto.rmm.software.TurnOnSoftwareAutoUpdateInput;
import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.service.rmm.schedule.ScheduleDeviceChange;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.targets.OssAuditTargets;
import com.openframe.audit.targets.ScheduleRemovals;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.knowledgebase.KnowledgeBaseArticleStatus;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemAttachment;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemType;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdate;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.document.ticket.TempAttachment;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.FleetCallResult;
import com.openframe.data.model.audit.FleetProxyCall;
import com.openframe.data.model.audit.ToolAnswer;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.EXECUTION_CANCEL;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_PUBLISH;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UNARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UNPUBLISH;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_RENAME;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_MOVE;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.LINK_CREATE;
import static com.openframe.data.document.audit.AuditAction.LINK_DELETE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_ADOPT;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_AUTO_UPDATE_ENABLE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_SET;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TAG_CREATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_ASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_DELETE;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_REQUESTER_SET;
import static com.openframe.data.document.audit.AuditAction.TICKET_REQUESTER_UNLINK;
import static com.openframe.data.document.audit.AuditAction.TICKET_STATUS_CHANGE;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.TOOL_PROXY_CALL_RUN;
import static com.openframe.data.document.audit.AuditDetailKey.ADDED;
import static com.openframe.data.document.audit.AuditDetailKey.ARTICLE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ASSIGNED_NAME;
import static com.openframe.data.document.audit.AuditDetailKey.ASSIGNED_TO;
import static com.openframe.data.document.audit.AuditDetailKey.ASSIGNEE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.ATTACHMENT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ATTACHMENT_TEMP_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.AUTO_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.BUNDLE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.COLOR;
import static com.openframe.data.document.audit.AuditDetailKey.COUNTDOWN_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.DEADLINE_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.DELETE_ATTACHMENT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.DESCRIPTION;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ENTITY_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.FILE_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.FROM_STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.KEY;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.METHOD;
import static com.openframe.data.document.audit.AuditDetailKey.MOVE_TO_ROOT;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.NOTE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.OFFLINE_BEHAVIOR;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.PACKAGES;
import static com.openframe.data.document.audit.AuditDetailKey.PARENT_ID;
import static com.openframe.data.document.audit.AuditDetailKey.PATH;
import static com.openframe.data.document.audit.AuditDetailKey.REASON;
import static com.openframe.data.document.audit.AuditDetailKey.RECONNECT_WINDOW_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED;
import static com.openframe.data.document.audit.AuditDetailKey.REOPEN_REASON;
import static com.openframe.data.document.audit.AuditDetailKey.REPEAT;
import static com.openframe.data.document.audit.AuditDetailKey.REQUESTER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.SENT_EMPTY;
import static com.openframe.data.document.audit.AuditDetailKey.SOFTWARE_ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.START_AT;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS_ID;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS_KIND;
import static com.openframe.data.document.audit.AuditDetailKey.SUMMARY;
import static com.openframe.data.document.audit.AuditDetailKey.TAG_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TAG_KEYS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.TARGET_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.TICKET_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.TIME_REFERENCE;
import static com.openframe.data.document.audit.AuditDetailKey.TO_STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.TO_STATUS_ID;
import static com.openframe.data.document.audit.AuditDetailKey.UPDATE_MODE;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@RequiredArgsConstructor
public class ApiAudit {

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;
    private final TagRepository tagRepository;
    private final KnowledgeBaseItemRepository knowledgeBaseItemRepository;
    private final IntegratedToolRepository toolRepository;
    private final ToolConnectionRepository toolConnectionRepository;
    private final MachineRepository machineRepository;

    public String parentEventId() {
        return auditRecorder.parentEventId();
    }

    public String rootEventId() {
        return auditRecorder.rootEventId();
    }

    public ItemAssignment assignItem(ItemAssignment assignment, Supplier<ItemAssignment> assign) {
        AuditCall auditCall = auditCallOfAssignment(LINK_CREATE, assignment);
        return auditedMethodRunner.run(auditCall, assign::get);
    }

    private static AuditCall auditCallOfAssignment(AuditAction action, ItemAssignment assignment) {
        AssignmentTargetType targetType = assignment.getTargetType();
        String targetId = assignment.getTargetId();
        Map<String, Object> details = Map.of(
                TARGET_TYPE.getKey(), auditTypeOf(targetType),
                TARGET_IDS.getKey(), List.of(targetId),
                TARGET_NAMES.getKey(), List.of(assignment.getDisplayName()));
        String linkedOrganizationId = targetType == AssignmentTargetType.ORGANIZATION ? targetId : null;
        String linkedDeviceId = targetType == AssignmentTargetType.DEVICE ? targetId : null;
        return AuditCall.of(action, auditTypeOf(assignment.getItemType()), assignment.getItemId(), details)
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

    public void unassignItem(ItemAssignment assignment, Runnable unassign) {
        AuditCall auditCall = auditCallOfAssignment(LINK_DELETE, assignment);
        auditedMethodRunner.runWithoutResult(auditCall, unassign);
    }

    public Tag createTag(String key, TagEntityType entityType, String description, String color, Supplier<Tag> create) {
        Map<String, Object> details = new HashMap<>();
        details.put(ENTITY_TYPE.getKey(), entityType);
        details.put(KEY.getKey(), key);
        details.put(DESCRIPTION.getKey(), description);
        details.put(COLOR.getKey(), color);
        AuditCall auditCall = AuditCall.of(TAG_CREATE, null, details)
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdOf(created -> ((Tag) created).getId())
                .withTargetNameOf(_ -> key);
        return auditedMethodRunner.run(auditCall, create::get);
    }

    public void recordTagRemovals(Tag tag, List<String> entityIds) {
        switch (tag.getEntityType()) {
            case TICKET -> auditRecorder.recordAll(tagRemovalEvents(TICKET_TAG_REMOVE, entityIds, tag));
            case SCRIPT -> auditRecorder.recordAll(tagRemovalEvents(SCRIPT_TAG_REMOVE, entityIds, tag));
            case KNOWLEDGE_ARTICLE -> auditRecorder.recordAllWithoutLoadingTargets(kbTagRemovalEvents(entityIds, tag));
            case DEVICE -> log.debug("Tag {} was on devices, only its deletion is recorded", tag.getId());
        }
    }

    private static List<AuditEntry> tagRemovalEvents(AuditAction action, List<String> targetIds, Tag tag) {
        Map<String, Object> details = tagDetails(tag.getId(), tag);
        return targetIds.stream()
                .map(targetId -> successEvent(action, targetId).details(details).build())
                .toList();
    }

    private static Map<String, Object> tagDetails(String tagId, Tag tag) {
        Map<String, Object> details = new HashMap<>();
        details.put(TAG_IDS.getKey(), List.of(tagId));
        details.put(TAG_KEYS.getKey(), tag == null ? null : List.of(tag.getKey()));
        return details;
    }

    private static AuditEntry.AuditEntryBuilder successEvent(AuditAction action, String targetId) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(targetId);
    }

    private List<AuditEntry> kbTagRemovalEvents(List<String> itemIds, Tag tag) {
        List<KnowledgeBaseItem> items = knowledgeBaseItemRepository.findAllById(itemIds);
        int gone = itemIds.size() - items.size();
        if (gone > 0) {
            log.info("Tag {} was on {} knowledge base item(s) that no longer exist", tag.getId(), gone);
        }
        Map<String, Object> details = tagDetails(tag.getId(), tag);
        return items.stream().map(item -> kbTagRemovalEvent(item, details)).toList();
    }

    private static AuditEntry kbTagRemovalEvent(KnowledgeBaseItem item, Map<String, Object> details) {
        return successEvent(KB_ITEM_TAG_REMOVE, item.getId())
                .targetType(kbTargetTypeOf(item))
                .targetName(item.getName())
                .details(details)
                .build();
    }

    private static AuditTargetType kbTargetTypeOf(KnowledgeBaseItem item) {
        boolean folder = item != null && item.getType() == KnowledgeBaseItemType.FOLDER;
        return folder ? AuditTargetType.KB_FOLDER : AuditTargetType.KB_ARTICLE;
    }

    public void recordScheduleRemovals(LifecycleChange change) {
        auditRecorder.recordAll(ScheduleRemovals.of(change));
    }

    public KnowledgeBaseItem renameKbItem(KnowledgeBaseItem item, Supplier<KnowledgeBaseItem> rename) {
        return auditedMethodRunner.run(updateActionOf(item.getType()), item.getId(), rename);
    }

    private static AuditAction updateActionOf(KnowledgeBaseItemType type) {
        return type == KnowledgeBaseItemType.FOLDER ? KB_FOLDER_RENAME : KB_ARTICLE_UPDATE;
    }

    public void archiveKbArticles(List<KnowledgeBaseItem> articles, Runnable archive) {
        List<AuditEntry> archived = articles.stream().map(ApiAudit::kbArchiveEvent).toList();
        archive.run();
        auditRecorder.recordAllWithoutLoadingTargets(archived);
    }

    private static AuditEntry kbArchiveEvent(KnowledgeBaseItem article) {
        String folderId = article.getParentId();
        KnowledgeBaseArticleStatus status = article.getStatus();
        if (status == KnowledgeBaseArticleStatus.ARCHIVED) {
            return kbMoveEvent(article, folderId, null);
        }
        Map<String, AuditChange> changes = Map.of(
                STATUS.getKey(), new AuditChange(status, KnowledgeBaseArticleStatus.ARCHIVED),
                PARENT_ID.getKey(), new AuditChange(folderId, null));
        return successEvent(KB_ARTICLE_ARCHIVE, article.getId())
                .targetName(article.getName())
                .changes(changes)
                .build();
    }

    private static AuditEntry kbMoveEvent(KnowledgeBaseItem item, String parentBefore, String parent) {
        return successEvent(KB_ITEM_MOVE, item.getId())
                .targetType(kbTargetTypeOf(item))
                .targetName(item.getName())
                .changes(Map.of(PARENT_ID.getKey(), new AuditChange(parentBefore, parent)))
                .build();
    }

    public void recordKbFolderDeleted(KnowledgeBaseItem folder) {
        AuditEntry entry = successEvent(KB_FOLDER_DELETE, folder.getId()).targetName(folder.getName()).build();
        auditRecorder.recordAllWithoutLoadingTargets(List.of(entry));
    }

    public void recordKbChildrenMoved(List<KnowledgeBaseItem> children, String folderIdBefore) {
        List<AuditEntry> moves = children.stream()
                .map(child -> kbMoveEvent(child, folderIdBefore, child.getParentId()))
                .toList();
        auditRecorder.recordAllWithoutLoadingTargets(moves);
    }

    public KnowledgeBaseItem updateKbArticle(UpdateArticleCommand cmd, KnowledgeBaseItemType type,
                                             Supplier<KnowledgeBaseItem> update) {
        Map<String, Object> requested = requestedDetails(cmd);
        AuditCall auditCall = AuditCall.of(updateActionOf(type), cmd.getId())
                .withDetailsOf(saved -> saved == null ? requested : Map.of());
        return auditedMethodRunner.run(auditCall, update::get);
    }

    private static Map<String, Object> requestedDetails(UpdateArticleCommand cmd) {
        Map<String, List<String>> tagsAndLinks = new HashMap<>();
        tagsAndLinks.put(TAG_IDS.getKey(), cmd.getTagIds());
        tagsAndLinks.put(ORGANIZATION_IDS.getKey(), cmd.getAssignedOrganizationIds());
        tagsAndLinks.put(DEVICE_IDS.getKey(), cmd.getAssignedDeviceIds());
        tagsAndLinks.put(TICKET_IDS.getKey(), cmd.getAssignedTicketIds());
        tagsAndLinks.put(ARTICLE_IDS.getKey(), cmd.getAssignedKnowledgeArticleIds());

        Map<String, Object> details = new HashMap<>(tagsAndLinks);
        details.put(SENT_EMPTY.getKey(), keysOfEmptyLists(tagsAndLinks));
        details.put(NAME.getKey(), cmd.getName());
        details.put(SUMMARY.getKey(), cmd.getSummary());
        details.put(PARENT_ID.getKey(), cmd.getParentId());
        details.put(MOVE_TO_ROOT.getKey(), cmd.isMoveToRoot() ? Boolean.TRUE : null);
        details.put(STATUS.getKey(), cmd.getStatus());
        details.put(ATTACHMENT_TEMP_IDS.getKey(), cmd.getAttachmentTempIds());
        details.put(DELETE_ATTACHMENT_IDS.getKey(), cmd.getDeleteAttachmentIds());
        return details;
    }

    private static List<String> keysOfEmptyLists(Map<String, List<String>> lists) {
        return lists.entrySet().stream()
                .filter(entry -> List.of().equals(entry.getValue()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public void recordKbStatusAndMove(KnowledgeBaseItem saved, KnowledgeBaseArticleStatus statusBefore,
                                      String parentBefore) {
        List<AuditEntry> entries = new ArrayList<>();
        KnowledgeBaseArticleStatus status = saved.getStatus();
        if (statusBefore != status) {
            AuditEntry statusChange = successEvent(statusActionOf(statusBefore, status), saved.getId())
                    .targetName(saved.getName())
                    .changes(Map.of(STATUS.getKey(), new AuditChange(statusBefore, status)))
                    .build();
            entries.add(statusChange);
        }
        String parent = saved.getParentId();
        if (!Objects.equals(parentBefore, parent)) {
            entries.add(kbMoveEvent(saved, parentBefore, parent));
        }
        auditRecorder.recordAllWithoutLoadingTargets(entries);
    }

    private static AuditAction statusActionOf(KnowledgeBaseArticleStatus before, KnowledgeBaseArticleStatus after) {
        if (after == KnowledgeBaseArticleStatus.ARCHIVED) {
            return KB_ARTICLE_ARCHIVE;
        }
        if (before == KnowledgeBaseArticleStatus.ARCHIVED) {
            return KB_ARTICLE_UNARCHIVE;
        }
        return after == KnowledgeBaseArticleStatus.PUBLISHED ? KB_ARTICLE_PUBLISH : KB_ARTICLE_UNPUBLISH;
    }

    public void recordKbAttachmentsDeleted(String articleId, List<KnowledgeBaseItemAttachment> attachments) {
        recordKbAttachmentChange(KB_ATTACHMENT_DELETE, articleId, attachments);
    }

    private void recordKbAttachmentChange(AuditAction action, String articleId,
                                          List<KnowledgeBaseItemAttachment> attachments) {
        if (attachments.isEmpty()) {
            return;
        }
        List<String> ids = attachments.stream().map(KnowledgeBaseItemAttachment::getId).toList();
        List<String> fileNames = attachments.stream().map(KnowledgeBaseItemAttachment::getFileName).toList();
        Map<String, Object> details = Map.of(
                ATTACHMENT_IDS.getKey(), ids,
                FILE_NAMES.getKey(), fileNames);
        AuditEntry entry = successEvent(action, articleId).details(details).build();
        auditRecorder.record(entry);
    }

    public KnowledgeBaseItem changeKbArticleStatus(KnowledgeBaseItem article, KnowledgeBaseArticleStatus status,
                                                   Supplier<KnowledgeBaseItem> change) {
        return auditedMethodRunner.run(statusActionOf(article.getStatus(), status), article.getId(), change);
    }

    public KnowledgeBaseItem moveKbItem(KnowledgeBaseItem item, String parentId, Supplier<KnowledgeBaseItem> move) {
        Map<String, Object> details = new HashMap<>();
        details.put(PARENT_ID.getKey(), parentId);
        return auditedMethodRunner.run(KB_ITEM_MOVE, kbTargetTypeOf(item), item.getId(), details, move);
    }

    public void addKbItemTag(String itemId, KnowledgeBaseItem item, String tagId, Tag tag, BooleanSupplier add) {
        auditedMethodRunner.runWhenChanged(KB_ITEM_TAG_ADD, kbTargetTypeOf(item), itemId, tagDetails(tagId, tag), add);
    }

    public void removeKbItemTag(String itemId, KnowledgeBaseItem item, String tagId, Tag tag,
                                BooleanSupplier remove) {
        AuditTargetType targetType = kbTargetTypeOf(item);
        Map<String, Object> details = tagDetails(tagId, tag);
        auditedMethodRunner.runWhenChanged(KB_ITEM_TAG_REMOVE, targetType, itemId, details, remove);
    }

    public void recordKbAttachmentsAdded(String articleId, List<KnowledgeBaseItemAttachment> saved) {
        recordKbAttachmentChange(KB_ATTACHMENT_ADD, articleId, saved);
    }

    public void recordKbAttachmentMoveFailed(String articleId, TempAttachment temp, Exception failure) {
        AuditEntry.AuditEntryBuilder entry = AuditEntry.builder()
                .action(KB_ATTACHMENT_ADD)
                .targetId(articleId)
                .details(Map.of(FILE_NAMES.getKey(), List.of(temp.getFileName())));
        auditRecorder.recordFailure(entry, failure);
    }

    public DispatchResponse cancelExecution(String machineId, String executionId, Supplier<String> executionRowId,
                                            Supplier<DispatchResponse> cancel) {
        Map<String, Object> details = Map.of(EXECUTION_IDS.getKey(), List.of(executionId));
        AuditCall auditCall = AuditCall.of(EXECUTION_CANCEL, null, details)
                .withTargetIdBeforeCall(executionRowId)
                .withCompare(false)
                .withTargetNameOf(_ -> executionId)
                .withDeviceIdOf(_ -> machineId);
        return auditedMethodRunner.run(auditCall, cancel::get);
    }

    public void recordScriptTagChanges(String scriptId, Set<String> before, Set<String> after) {
        List<String> added = after.stream().filter(tagId -> !before.contains(tagId)).toList();
        List<String> removed = before.stream().filter(tagId -> !after.contains(tagId)).toList();
        recordTagChanges(scriptId, SCRIPT_TAG_ADD, added, SCRIPT_TAG_REMOVE, removed);
    }

    private void recordTagChanges(String targetId, AuditAction addAction, List<String> added, AuditAction removeAction,
                                  List<String> removed) {
        List<String> changedTagIds = Stream.of(added, removed).flatMap(Collection::stream).toList();
        if (changedTagIds.isEmpty()) {
            return;
        }
        Map<String, Tag> tags = tagRepository.findAllById(changedTagIds).stream()
                .collect(Collectors.toMap(Tag::getId, Function.identity()));
        Stream<AuditEntry> additions = tagEvents(addAction, targetId, added, tags);
        Stream<AuditEntry> removals = tagEvents(removeAction, targetId, removed, tags);
        List<AuditEntry> events = Stream.concat(additions, removals).toList();
        auditRecorder.recordAll(events);
    }

    private static Stream<AuditEntry> tagEvents(AuditAction action, String targetId, List<String> tagIds,
                                                Map<String, Tag> tags) {
        return tagIds.stream().map(tagId -> tagEvent(action, targetId, tagId, tags.get(tagId)));
    }

    private static AuditEntry tagEvent(AuditAction action, String targetId, String tagId, Tag tag) {
        Map<String, Object> details = tagDetails(tagId, tag);
        return successEvent(action, targetId).details(details).build();
    }

    public static final class BundleSubmit {

        private final Map<String, Object> details = new HashMap<>();
        private List<String> packageNames;

        public void settingsChosen(PackageUpdateSettings updateSettings, SoftwareAutoUpdate autoUpdate) {
            details.putAll(settingsDetails(updateSettings));
            details.put(AUTO_UPDATE.getKey(), autoUpdate != null && autoUpdate.isEnabled() ? true : null);
        }

        public void packagesChosen(List<SoftwareBundlePackage> packages) {
            packageNames = SoftwareBundlePackage.namesOf(packages);
        }

        public void sent(List<SoftwareBundlePackage> packages, List<String> executionIds) {
            packagesChosen(packages);
            details.put(EXECUTION_IDS.getKey(), executionIds);
        }
    }

    public SoftwareBundleResponse submitBundle(SubmitSoftwareBundleInput input, List<String> machineIds,
                                               Function<BundleSubmit, SoftwareBundleResponse> submit) {
        BundleSubmit submitted = new BundleSubmit();
        submitted.details.putAll(askedDetailsOf(input, machineIds));
        submitted.packageNames = askedPackageNamesOf(input);
        return auditedMethodRunner.run(auditCallOfSubmit(input, machineIds, submitted), () -> submit.apply(submitted));
    }

    private static Map<String, Object> askedDetailsOf(SubmitSoftwareBundleInput input, List<String> machineIds) {
        Map<String, Object> details = new HashMap<>();
        details.put(BUNDLE_IDS.getKey(), List.of(input.getId()));
        if (input.getSchedule() != null) {
            details.put(SOFTWARE_ACTION.getKey(), input.getAction());
        }
        if (input.getSchedule() != null || machineIds.size() > 1) {
            details.put(MACHINE_IDS.getKey(), machineIds);
        }
        return details;
    }

    private static List<String> askedPackageNamesOf(SubmitSoftwareBundleInput input) {
        return input.getPackages().stream()
                .map(ApiAudit::askedPackageNameOf)
                .filter(Objects::nonNull)
                .toList();
    }

    private static String askedPackageNameOf(SoftwarePackageInput softwarePackage) {
        String packageName = softwarePackage.getPackageName();
        return hasText(packageName) ? packageName : softwarePackage.getSoftwareId();
    }

    private static AuditCall auditCallOfSubmit(SubmitSoftwareBundleInput input, List<String> machineIds,
                                               BundleSubmit submitted) {
        if (input.getSchedule() != null) {
            return AuditCall.of(SOFTWARE_SCHEDULE_CREATE, null)
                    .withCompare(false)
                    .withTargetNameOf(_ -> input.getSchedule().getName())
                    .withTargetIdInResult(true)
                    .withTargetIdOf(result -> ((SoftwareBundleResponse) result).getScheduleId())
                    .withDetailsOf(result -> scheduleDetailsOf(submitted, input.getSchedule(), result));
        }
        String machineId = onlyMachineOf(machineIds);
        AuditAction action = switch (input.getAction()) {
            case INSTALL -> SOFTWARE_INSTALL;
            case UPDATE -> SOFTWARE_UPDATE;
            case ADOPT -> SOFTWARE_ADOPT;
        };
        return AuditCall.of(action, null, submitted.details)
                .withCompare(false)
                .withTargetNameOf(_ -> String.join(", ", submitted.packageNames))
                .withDeviceIdOf(_ -> machineId);
    }

    private static String onlyMachineOf(List<String> machineIds) {
        return machineIds.size() == 1 ? machineIds.getFirst() : null;
    }

    private static Map<String, Object> scheduleDetailsOf(BundleSubmit submitted, SoftwareBundleScheduleInput schedule,
                                                         Object result) {
        Map<String, Object> details = new HashMap<>(submitted.details);
        details.put(PACKAGES.getKey(), submitted.packageNames);
        if (result == null) {
            details.put(START_AT.getKey(), schedule.getStartAt());
            details.put(REPEAT.getKey(), schedule.getRepeat());
            details.put(OFFLINE_BEHAVIOR.getKey(), schedule.getOfflineBehavior());
            details.put(RECONNECT_WINDOW_SECONDS.getKey(), schedule.getReconnectWindowSeconds());
            details.put(TIME_REFERENCE.getKey(), schedule.getTimeReference());
        }
        return details;
    }

    private static Map<String, Object> settingsDetails(PackageUpdateSettings settings) {
        if (settings == null) {
            return Map.of();
        }
        Map<String, Object> details = new HashMap<>();
        details.put(UPDATE_MODE.getKey(), settings.getMode());
        details.put(DEADLINE_SECONDS.getKey(), settings.getDeadlineSeconds());
        details.put(COUNTDOWN_SECONDS.getKey(), settings.getCountdownSeconds());
        return details;
    }

    public static final class AutoUpdateTurnOn {

        private final Map<String, Object> details = new HashMap<>();

        public void devicesFound(List<String> machineIds) {
            details.put(MACHINE_IDS.getKey(), machineIds);
        }

        public void settingsChosen(PackageUpdateSettings settings) {
            details.putAll(settingsDetails(settings));
        }

        public void devicesChanged(List<String> added, List<String> removed) {
            details.put(ADDED.getKey(), added);
            details.put(REMOVED.getKey(), removed);
        }
    }

    public SoftwareResponse turnOnAutoUpdate(TurnOnSoftwareAutoUpdateInput input,
                                             Function<AutoUpdateTurnOn, SoftwareResponse> turnOn) {
        AutoUpdateTurnOn turnedOn = new AutoUpdateTurnOn();
        Map<String, Object> details = turnedOn.details;
        details.put(BUNDLE_IDS.getKey(), List.of(input.getBundleId()));
        AuditCall auditCall = AuditCall.of(SOFTWARE_AUTO_UPDATE_ENABLE, input.getSoftwareId(), details)
                .withCompare(false)
                .withTargetNameOf(result -> result instanceof SoftwareResponse software ? software.getName() : null);
        return auditedMethodRunner.run(auditCall, () -> turnOn.apply(turnedOn));
    }

    public static final class SoftwareAdopt {

        private final Map<String, Object> details = new HashMap<>();
        private String packageName;
        private List<String> machineIds;

        public void packageChosen(String packageName) {
            this.packageName = packageName;
        }

        public void sent(List<String> targets, String executionId) {
            setMachineIds(targets);
            details.put(EXECUTION_IDS.getKey(), List.of(executionId));
        }

        private void setMachineIds(List<String> machineIds) {
            this.machineIds = machineIds;
            details.put(MACHINE_IDS.getKey(), machineIds.size() > 1 ? machineIds : null);
        }
    }

    public List<String> adoptSoftware(String softwareId, List<String> machineIds,
                                      Function<SoftwareAdopt, List<String>> adopt) {
        SoftwareAdopt adoption = new SoftwareAdopt();
        adoption.setMachineIds(machineIds);
        AuditCall auditCall = AuditCall.of(SOFTWARE_ADOPT, softwareId, adoption.details)
                .withCompare(false)
                .withTargetNameOf(_ -> adoption.packageName)
                .withDeviceIdOf(_ -> onlyMachineOf(adoption.machineIds));
        return auditedMethodRunner.run(auditCall, () -> adopt.apply(adoption));
    }

    public void recordSoftwareScheduleDevicesChanged(String scheduleId, ScheduleDeviceChange change) {
        if (change.isEmpty()) {
            return;
        }
        Map<String, Object> details = Map.of(
                ADDED.getKey(), change.added(),
                REMOVED.getKey(), change.removed());
        AuditEntry entry = successEvent(SOFTWARE_SCHEDULE_DEVICES_SET, scheduleId).details(details).build();
        auditRecorder.record(entry);
    }

    public static final class TicketTransition {

        private final Map<String, Object> details = new HashMap<>();

        public void statusesFound(TicketStatusDefinition from, TicketStatusDefinition to) {
            details.put(FROM_STATUS.getKey(), from.getName());
            details.put(TO_STATUS.getKey(), to.getName());
        }
    }

    public Ticket transitionTicket(TransitionTicketInput input, Function<TicketTransition, Ticket> transition) {
        TicketTransition ticketTransition = new TicketTransition();
        Map<String, Object> details = ticketTransition.details;
        details.put(TO_STATUS_ID.getKey(), input.getToStatusId());
        details.put(REASON.getKey(), input.getReason());
        details.put(REOPEN_REASON.getKey(), input.getReopenReason());
        AuditCall auditCall = AuditCall.of(TICKET_STATUS_CHANGE, input.getTicketId(), details);
        return auditedMethodRunner.run(auditCall, () -> transition.apply(ticketTransition));
    }

    public void recordTicketsMovedToStatus(List<Ticket> tickets, TicketStatusDefinition from,
                                           TicketStatusDefinition to) {
        List<AuditEntry> events = tickets.stream()
                .map(ticket -> ticketStatusEvent(ticket, from, to))
                .toList();
        auditRecorder.recordAllWithoutLoadingTargets(events);
    }

    private static AuditEntry ticketStatusEvent(Ticket ticket, TicketStatusDefinition from,
                                                TicketStatusDefinition to) {
        Map<String, Object> details = Map.of(
                FROM_STATUS.getKey(), from.getName(),
                TO_STATUS.getKey(), to.getName());
        Map<String, AuditChange> changes = new HashMap<>();
        changes.put(STATUS_ID.getKey(), new AuditChange(ticket.getStatusId(), to.getId()));
        if (ticket.getStatusKind() != to.getKind()) {
            changes.put(STATUS_KIND.getKey(), new AuditChange(ticket.getStatusKind(), to.getKind()));
        }
        return ticketEvent(TICKET_STATUS_CHANGE, ticket).details(details).changes(changes).build();
    }

    private static AuditEntry.AuditEntryBuilder ticketEvent(AuditAction action, Ticket ticket) {
        return successEvent(action, ticket.getId())
                .targetName(OssAuditTargets.ticketName(ticket))
                .organizationId(ticket.getOrganizationId())
                .deviceId(ticket.getDeviceId());
    }

    public TicketNote updateTicketNote(TicketNote note, boolean unchanged, Supplier<TicketNote> update) {
        Map<String, Object> details = Map.of(NOTE_IDS.getKey(), List.of(note.getId()));
        AuditCall auditCall = AuditCall.of(TICKET_NOTE_UPDATE, note.getTicketId(), details)
                .withCompare(false)
                .withStoreIf(_ -> !unchanged);
        return auditedMethodRunner.run(auditCall, update::get);
    }

    public void deleteTicketNote(TicketNote note, Runnable delete) {
        Map<String, Object> details = Map.of(NOTE_IDS.getKey(), List.of(note.getId()));
        AuditCall auditCall = AuditCall.of(TICKET_NOTE_DELETE, note.getTicketId(), details).withCompare(false);
        auditedMethodRunner.runWithoutResult(auditCall, delete);
    }

    public void recordTicketAssigneeChange(Ticket saved, String assigneeBefore, String assigneeNameBefore) {
        String assignee = saved.getAssignedTo();
        if (Objects.equals(assigneeBefore, assignee)) {
            return;
        }
        Map<String, AuditChange> changes = Map.of(
                ASSIGNED_TO.getKey(), new AuditChange(assigneeBefore, assignee),
                ASSIGNED_NAME.getKey(), new AuditChange(assigneeNameBefore, saved.getAssignedName()));
        AuditEntry entry = ticketEvent(TICKET_ASSIGN, saved)
                .details(Map.of(ASSIGNEE_ID.getKey(), assignee))
                .changes(changes)
                .build();
        auditRecorder.recordAllWithoutLoadingTargets(List.of(entry));
    }

    public void recordTicketRequesterChange(Ticket saved, String requesterIdBefore) {
        String requesterId = saved.requesterProfileId();
        if (Objects.equals(requesterIdBefore, requesterId)) {
            return;
        }
        AuditEntry entry = ticketEvent(requesterId == null ? TICKET_REQUESTER_UNLINK : TICKET_REQUESTER_SET, saved)
                .changes(Map.of(REQUESTER_ID.getKey(), new AuditChange(requesterIdBefore, requesterId)))
                .build();
        auditRecorder.recordAllWithoutLoadingTargets(List.of(entry));
    }

    public void addTicketTag(String ticketId, String tagId, Tag tag, BooleanSupplier add) {
        auditedMethodRunner.runWhenChanged(TICKET_TAG_ADD, TICKET, ticketId, tagDetails(tagId, tag), add);
    }

    public void removeTicketTag(String ticketId, String tagId, Tag tag, BooleanSupplier remove) {
        auditedMethodRunner.runWhenChanged(TICKET_TAG_REMOVE, TICKET, ticketId, tagDetails(tagId, tag), remove);
    }

    public void recordTicketTagChanges(String ticketId, List<String> added, List<String> removed) {
        recordTagChanges(ticketId, TICKET_TAG_ADD, added, TICKET_TAG_REMOVE, removed);
    }

    public Map<String, String> admitToolCall(String toolId, String method, String toolPath,
                                             Supplier<Map<String, String>> admit) {
        try {
            return admit.get();
        } catch (RuntimeException refusal) {
            recordToolEndpointRefused(toolId, method, toolPath, refusal);
            throw refusal;
        }
    }

    private void recordToolEndpointRefused(String toolId, String method, String toolPath, RuntimeException refusal) {
        if (!auditedMethodRunner.isEnabled()) {
            return;
        }
        Optional<IntegratedTool> tool = toolRepository.findByKey(toolId);
        AuditEntry.AuditEntryBuilder entry = AuditEntry.builder()
                .action(TOOL_ENDPOINT_REFUSE)
                .targetId(tool.map(IntegratedTool::getId).orElse(null))
                .targetName(tool.map(IntegratedTool::getName).orElse(toolId))
                .details(toolCallDetails(method, toolPath));
        auditRecorder.recordOnce(entry, refusal, toolId + " " + method + " " + toolPath);
    }

    private static Map<String, Object> toolCallDetails(String method, String toolPath) {
        return Map.of(
                METHOD.getKey(), method,
                PATH.getKey(), toolPath);
    }

    public ResponseEntity<String> runToolProxyCall(IntegratedTool tool, String method, String toolPath, String body,
                                                   Function<String, ResponseEntity<String>> read,
                                                   Supplier<ResponseEntity<String>> work) {
        if (!auditedMethodRunner.isEnabled()) {
            return work.get();
        }
        return FleetProxyCall.of(tool, method, toolPath, body)
                .map(call -> runFleetCall(call, read, work))
                .orElseGet(() -> runPlainCall(tool, method, toolPath, work));
    }

    private ResponseEntity<String> runFleetCall(FleetProxyCall call, Function<String, ResponseEntity<String>> read,
                                                Supplier<ResponseEntity<String>> work) {
        Map<String, String> bodyBeforeByPath = new HashMap<>();
        call.pathsToReadBefore().forEach(path ->
                readBodyBeforeCall(path, read).ifPresent(body -> bodyBeforeByPath.put(path, body)));
        return runAndRecord(work, answer -> recordFleetCall(call, answer, bodyBeforeByPath));
    }

    private static Optional<String> readBodyBeforeCall(String path, Function<String, ResponseEntity<String>> read) {
        try {
            ResponseEntity<String> response = read.apply(path);
            if (response.getStatusCode().is2xxSuccessful()) {
                return Optional.ofNullable(response.getBody());
            }
            log.warn("Fleet answered {} to {}, the audit event is stored without the state before the call",
                    response.getStatusCode().value(), path);
        } catch (RuntimeException e) {
            log.warn("Fleet did not answer {}, the audit event is stored without the state before the call: {}",
                    path, e.getMessage());
        }
        return Optional.empty();
    }

    private static ResponseEntity<String> runAndRecord(Supplier<ResponseEntity<String>> work,
                                                       Consumer<ToolAnswer> recordAnswer) {
        ToolAnswer answer = ToolAnswer.NONE;
        try {
            ResponseEntity<String> response = work.get();
            answer = new ToolAnswer(response.getStatusCode().value(), response.getBody());
            return response;
        } finally {
            recordAnswer.accept(answer);
        }
    }

    private void recordFleetCall(FleetProxyCall call, ToolAnswer answer, Map<String, String> bodyBeforeByPath) {
        try {
            FleetCallResult result = call.resultOf(answer, bodyBeforeByPath);
            Map<String, String> machineIdByHostId = findMachineIdByHostId(result.hostIds());
            List<Machine> changedDevices = result.changesSeveralDevices()
                    ? machineRepository.findByMachineIdIn(machineIdByHostId.values()) : List.of();
            auditRecorder.recordAll(result.events(machineIdByHostId, changedDevices));
        } catch (RuntimeException e) {
            log.error("Audit events of a Fleet call not recorded", e);
        }
    }

    private Map<String, String> findMachineIdByHostId(List<String> hostIds) {
        if (hostIds.isEmpty()) {
            return Map.of();
        }
        List<ToolConnection> connections = toolConnectionRepository
                .findByAgentToolIdInAndToolTypeOrderByConnectedAtDesc(hostIds, ToolType.FLEET_MDM);
        return ToolConnection.machineIdByAgentToolId(connections);
    }

    private ResponseEntity<String> runPlainCall(IntegratedTool tool, String method, String toolPath,
                                                Supplier<ResponseEntity<String>> work) {
        return runAndRecord(work, answer -> recordToolCall(tool, method, toolPath, answer));
    }

    private void recordToolCall(IntegratedTool tool, String method, String toolPath, ToolAnswer answer) {
        AuditEntry entry = AuditEntry.builder()
                .action(TOOL_PROXY_CALL_RUN)
                .outcome(answer.outcome())
                .reason(answer.failureReason())
                .targetId(tool.getId())
                .targetName(tool.getName())
                .details(toolCallDetails(method, toolPath))
                .build();
        auditRecorder.recordAllWithoutLoadingTargets(List.of(entry));
    }
}
