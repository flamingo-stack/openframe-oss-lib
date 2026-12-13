package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventDetails;
import com.openframe.api.dto.knowledgebase.UpdateArticleCommand;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.script.BatchRunScriptInput;
import com.openframe.api.dto.rmm.script.RunScriptInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleScheduleInput;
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
import com.openframe.audit.targets.ToolCredentialParts;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.knowledgebase.KnowledgeBaseArticleStatus;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemAttachment;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdate;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.document.ticket.TempAttachment;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.nats.rmm.util.ScriptArgsTokenizer;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.AUDIT_LOG_EVENT_VIEW;
import static com.openframe.data.document.audit.AuditAction.EXECUTION_CANCEL;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_PUBLISH;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UNARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UNPUBLISH;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_DOWNLOAD;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_RENAME;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_MOVE;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.LINK_CREATE;
import static com.openframe.data.document.audit.AuditAction.LINK_DELETE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_RUN;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_RUN;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_ADOPT;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_AUTO_UPDATE_ENABLE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_SET;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TAG_CREATE;
import static com.openframe.data.document.audit.AuditAction.TAG_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_ASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_DELETE;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_STATUS_CHANGE;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditDetailKey.ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.ADDED;
import static com.openframe.data.document.audit.AuditDetailKey.ARGS_OVERRIDDEN;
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
import static com.openframe.data.document.audit.AuditDetailKey.ENV_VAR_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.FILE_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.KEY;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.MOVE_TO_ROOT;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.NOTE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.PACKAGES;
import static com.openframe.data.document.audit.AuditDetailKey.PARENT_ID;
import static com.openframe.data.document.audit.AuditDetailKey.PRIVILEGE_LEVEL;
import static com.openframe.data.document.audit.AuditDetailKey.REASON;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED;
import static com.openframe.data.document.audit.AuditDetailKey.REOPEN_REASON;
import static com.openframe.data.document.audit.AuditDetailKey.REPEAT;
import static com.openframe.data.document.audit.AuditDetailKey.SCRIPT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.SHELL;
import static com.openframe.data.document.audit.AuditDetailKey.SOFTWARE_ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.SOFTWARE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.SOURCE;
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
import static com.openframe.data.document.audit.AuditDetailKey.TO_STATUS_ID;
import static com.openframe.data.document.audit.AuditDetailKey.UNSAVED_DRAFT;
import static com.openframe.data.document.audit.AuditDetailKey.UPDATE_MODE;
import static com.openframe.data.document.audit.AuditDetailKey.VIA;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@RequiredArgsConstructor
public class ApiAudit {

    private final AuditedMethodRunner auditedMethodRunner;
    private final AuditRecorder auditRecorder;

    public <T> T assignItem(AssignmentItemType itemType, String itemId, AssignmentTargetType targetType,
                            String targetId, String targetName, Supplier<T> assign) {
        AuditCall auditCall = auditCallOfAssignment(LINK_CREATE, itemType, itemId, targetType, targetId, targetName);
        return auditedMethodRunner.run(auditCall, assign::get);
    }

    private static AuditCall auditCallOfAssignment(AuditAction action, AssignmentItemType itemType, String itemId,
                                                   AssignmentTargetType targetType, String targetId,
                                                   String targetName) {
        Map<String, Object> details = Map.of(TARGET_TYPE.getKey(), auditTypeOf(targetType),
                TARGET_IDS.getKey(), List.of(targetId), TARGET_NAMES.getKey(), List.of(targetName));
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

    public void unassignItem(AssignmentItemType itemType, String itemId, AssignmentTargetType targetType,
                             String targetId, String targetName, Runnable unassign) {
        AuditCall auditCall = auditCallOfAssignment(LINK_DELETE, itemType, itemId, targetType, targetId, targetName);
        auditedMethodRunner.runWithoutResult(auditCall, unassign);
    }

    public AuditEventDetails openAuditEvent(String eventId, Supplier<AuditEventDetails> open) {
        AuditCall auditCall = AuditCall.of(AUDIT_LOG_EVENT_VIEW, eventId)
                .withOrganizationIdOf(result -> result instanceof AuditEventDetails event ? event.getOrganizationId() : null)
                .withDeviceIdOf(result -> result instanceof AuditEventDetails event ? event.getDeviceId() : null)
                .withDetailsFromResult(result -> result instanceof AuditEventDetails event
                        ? Map.of(ACTION.getKey(), event.getAction()) : Map.of());
        return auditedMethodRunner.run(auditCall, open::get);
    }

    public Tag createTag(String key, TagEntityType entityType, String description, String color, Supplier<Tag> create) {
        Map<String, Object> details = new HashMap<>();
        details.put(ENTITY_TYPE.getKey(), entityType);
        withAskedValues(details, key, description, color);
        AuditCall auditCall = AuditCall.of(TAG_CREATE, null, details)
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(created -> ((Tag) created).getId())
                .withTargetNameOf(_ -> key);
        return auditedMethodRunner.run(auditCall, create::get);
    }

    private static Map<String, Object> withAskedValues(Map<String, Object> details, String key,
                                                       String description, String color) {
        details.put(KEY.getKey(), key);
        details.put(DESCRIPTION.getKey(), description);
        details.put(COLOR.getKey(), color);
        return details;
    }

    public Tag updateTag(String tagId, String key, String description, String color, Supplier<Tag> find,
                         Function<Tag, Tag> update) {
        Map<String, Object> details = new HashMap<>();
        AuditCall auditCall = AuditCall.of(TAG_UPDATE, tagId, details)
                .withDetailsFromResult(updatedTag -> updatedTag == null
                        ? withAskedValues(details, key, description, color) : details);
        return auditedMethodRunner.run(auditCall, () -> {
            Tag tag = find.get();
            details.put(ENTITY_TYPE.getKey(), tag.getEntityType());
            return update.apply(tag);
        });
    }

    public void recordTagRemovals(Tag tag, List<String> entityIds,
                                  Function<List<String>, List<KnowledgeBaseItem>> itemsById) {
        auditRecorder.recordAll(removalEventsOf(tag, entityIds, itemsById));
    }

    private List<AuditEntry> removalEventsOf(Tag tag, List<String> entityIds,
                                             Function<List<String>, List<KnowledgeBaseItem>> itemsById) {
        return switch (tag.getEntityType()) {
            case TICKET -> entityIds.stream()
                    .map(ticketId -> removalEventOf(TICKET_TAG_REMOVE, AuditTargetType.TICKET, ticketId, tag))
                    .toList();
            case SCRIPT -> entityIds.stream()
                    .map(scriptId -> removalEventOf(SCRIPT_TAG_REMOVE, AuditTargetType.SCRIPT, scriptId, tag))
                    .toList();
            case KNOWLEDGE_ARTICLE -> knowledgeBaseRemovalEventsOf(tag, entityIds, itemsById);
            case DEVICE -> List.of();
        };
    }

    private static List<AuditEntry> knowledgeBaseRemovalEventsOf(Tag tag, List<String> itemIds,
                                                                 Function<List<String>, List<KnowledgeBaseItem>> itemsById) {
        List<KnowledgeBaseItem> items = itemsById.apply(itemIds);
        int gone = itemIds.size() - items.size();
        if (gone > 0) {
            log.info("Tag {} was on {} knowledge base item(s) that no longer exist", tag.getId(), gone);
        }
        return items.stream()
                .map(item -> removalEventOf(KB_ITEM_TAG_REMOVE, kbTargetTypeOf(item), item.getId(), tag))
                .toList();
    }

    private static AuditEntry removalEventOf(AuditAction action, AuditTargetType targetType, String entityId, Tag tag) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetType(targetType)
                .targetId(entityId)
                .details(Map.of(TAG_IDS.getKey(), List.of(tag.getId()), TAG_KEYS.getKey(), List.of(tag.getKey())))
                .build();
    }

    private static AuditTargetType kbTargetTypeOf(KnowledgeBaseItem item) {
        boolean folder = item != null && item.getType() == KnowledgeBaseItemType.FOLDER;
        return folder ? AuditTargetType.KB_FOLDER : AuditTargetType.KB_ARTICLE;
    }

    public void recordScheduleRemovals(LifecycleChange change) {
        auditRecorder.recordAll(ScheduleRemovals.of(change));
    }

    public record AttachmentResult<T>(T value, KnowledgeBaseItemAttachment attachment) {
    }

    public String downloadKbAttachment(String attachmentId, Supplier<AttachmentResult<String>> download) {
        return runAudited(KB_ATTACHMENT_DOWNLOAD, attachmentId, download);
    }

    private <T> T runAudited(AuditAction action, String attachmentId, Supplier<AttachmentResult<T>> work) {
        AuditCall auditCall = AuditCall.of(action, null)
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(result -> ((AttachmentResult<?>) result).attachment().getItemId())
                .withDetailsFromResult(result -> attachmentDetails(attachmentId, (AttachmentResult<?>) result));
        return auditedMethodRunner.run(auditCall, work::get).value();
    }

    private static Map<String, Object> attachmentDetails(String attachmentId, AttachmentResult<?> result) {
        if (result == null) {
            return Map.of(ATTACHMENT_IDS.getKey(), List.of(attachmentId));
        }
        return Map.of(ATTACHMENT_IDS.getKey(), List.of(attachmentId),
                FILE_NAMES.getKey(), List.of(result.attachment().getFileName()));
    }

    public void deleteKbAttachment(String attachmentId, Supplier<AttachmentResult<String>> delete) {
        runAudited(KB_ATTACHMENT_DELETE, attachmentId, delete);
    }

    public KnowledgeBaseItem renameKbItem(String id, KnowledgeBaseItemType type, Supplier<KnowledgeBaseItem> rename) {
        return auditedMethodRunner.run(renameActionOf(type), id, rename);
    }

    private static AuditAction renameActionOf(KnowledgeBaseItemType type) {
        return type == KnowledgeBaseItemType.FOLDER ? KB_FOLDER_RENAME : KB_ARTICLE_UPDATE;
    }

    public void archiveKbArticles(List<KnowledgeBaseItem> articles, String folderId, Runnable archive) {
        List<AuditEntry> archived = articles.stream().map(article -> archiveEventOf(article, folderId)).toList();
        archive.run();
        auditRecorder.recordAllWithoutLoadingTargets(archived);
    }

    private static AuditEntry archiveEventOf(KnowledgeBaseItem article, String folderId) {
        AuditChange parentChange = new AuditChange(folderId, null);
        KnowledgeBaseArticleStatus status = article.getStatus();
        if (status == KnowledgeBaseArticleStatus.ARCHIVED) {
            return childEvent(KB_ITEM_MOVE, article.getId())
                    .targetType(AuditTargetType.KB_ARTICLE)
                    .targetName(article.getName())
                    .changes(Map.of(PARENT_ID.getKey(), parentChange))
                    .build();
        }
        return childEvent(KB_ARTICLE_ARCHIVE, article.getId())
                .targetName(article.getName())
                .changes(Map.of(STATUS.getKey(), new AuditChange(status, KnowledgeBaseArticleStatus.ARCHIVED),
                        PARENT_ID.getKey(), parentChange))
                .build();
    }

    private static AuditEntry.AuditEntryBuilder childEvent(AuditAction action, String itemId) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(itemId);
    }

    public void recordKbFolderDeleted(KnowledgeBaseItem folder) {
        auditRecorder.record(childEvent(KB_FOLDER_DELETE, folder.getId()).targetName(folder.getName()).build());
    }

    public void recordKbChildrenMoved(List<KnowledgeBaseItem> children, String currentFolderId,
                                      String targetFolderId) {
        List<AuditEntry> moves = children.stream()
                .map(child -> childEvent(KB_ITEM_MOVE, child.getId())
                        .targetType(kbTargetTypeOf(child))
                        .targetName(child.getName())
                        .changes(Map.of(PARENT_ID.getKey(), new AuditChange(currentFolderId, targetFolderId)))
                        .build())
                .toList();
        auditRecorder.recordAllWithoutLoadingTargets(moves);
    }

    public KnowledgeBaseItem updateKbArticle(UpdateArticleCommand cmd, KnowledgeBaseItemType type,
                                             Supplier<KnowledgeBaseItem> update) {
        Map<String, Object> requested = requestedDetails(cmd);
        AuditCall auditCall = AuditCall.of(renameActionOf(type), cmd.getId(), requested)
                .withDetailsFromResult(saved -> saved == null ? requested : Map.of());
        return auditedMethodRunner.run(auditCall, update::get);
    }

    private static Map<String, Object> requestedDetails(UpdateArticleCommand cmd) {
        Map<String, Object> details = new HashMap<>();
        details.put(NAME.getKey(), cmd.getName());
        details.put(SUMMARY.getKey(), cmd.getSummary());
        details.put(PARENT_ID.getKey(), cmd.getParentId());
        details.put(MOVE_TO_ROOT.getKey(), cmd.isMoveToRoot() ? Boolean.TRUE : null);
        details.put(STATUS.getKey(), cmd.getStatus());
        details.put(TAG_IDS.getKey(), cmd.getTagIds());
        details.put(ORGANIZATION_IDS.getKey(), cmd.getAssignedOrganizationIds());
        details.put(DEVICE_IDS.getKey(), cmd.getAssignedDeviceIds());
        details.put(TICKET_IDS.getKey(), cmd.getAssignedTicketIds());
        details.put(ARTICLE_IDS.getKey(), cmd.getAssignedKnowledgeArticleIds());
        details.put(ATTACHMENT_TEMP_IDS.getKey(), cmd.getAttachmentTempIds());
        details.put(DELETE_ATTACHMENT_IDS.getKey(), cmd.getDeleteAttachmentIds());
        return details;
    }

    public void recordKbStatusAndMove(KnowledgeBaseItem saved, KnowledgeBaseArticleStatus statusBefore,
                                      String parentBefore) {
        String id = saved.getId();
        KnowledgeBaseArticleStatus status = saved.getStatus();
        if (statusBefore != status) {
            auditRecorder.record(childEvent(statusAction(statusBefore, status), id)
                    .changes(Map.of(STATUS.getKey(), new AuditChange(statusBefore, status)))
                    .build());
        }
        if (!Objects.equals(parentBefore, saved.getParentId())) {
            auditRecorder.record(childEvent(KB_ITEM_MOVE, id)
                    .targetType(kbTargetTypeOf(saved))
                    .changes(Map.of(PARENT_ID.getKey(), new AuditChange(parentBefore, saved.getParentId())))
                    .build());
        }
    }

    private static AuditAction statusAction(KnowledgeBaseArticleStatus before, KnowledgeBaseArticleStatus after) {
        if (after == KnowledgeBaseArticleStatus.ARCHIVED) {
            return KB_ARTICLE_ARCHIVE;
        }
        if (before == KnowledgeBaseArticleStatus.ARCHIVED) {
            return KB_ARTICLE_UNARCHIVE;
        }
        return after == KnowledgeBaseArticleStatus.PUBLISHED ? KB_ARTICLE_PUBLISH : KB_ARTICLE_UNPUBLISH;
    }

    public void recordKbAttachmentsDeleted(String articleId, List<KnowledgeBaseItemAttachment> attachments) {
        if (attachments.isEmpty()) {
            return;
        }
        List<String> ids = attachments.stream().map(KnowledgeBaseItemAttachment::getId).toList();
        List<String> fileNames = attachments.stream().map(KnowledgeBaseItemAttachment::getFileName).toList();
        auditRecorder.record(childEvent(KB_ATTACHMENT_DELETE, articleId)
                .details(Map.of(ATTACHMENT_IDS.getKey(), ids, FILE_NAMES.getKey(), fileNames))
                .build());
    }

    public KnowledgeBaseItem changeKbArticleStatus(String id, KnowledgeBaseArticleStatus before,
                                                   KnowledgeBaseArticleStatus status,
                                                   Supplier<KnowledgeBaseItem> change) {
        return auditedMethodRunner.run(statusAction(before, status), id, change);
    }

    public KnowledgeBaseItem moveKbItem(String id, KnowledgeBaseItem item, String parentId,
                                        Supplier<KnowledgeBaseItem> move) {
        Map<String, Object> details = new HashMap<>();
        details.put(PARENT_ID.getKey(), parentId);
        return auditedMethodRunner.run(KB_ITEM_MOVE, kbTargetTypeOf(item), id, details, move);
    }

    public void addKbItemTag(String itemId, KnowledgeBaseItem item, String tagId, Tag tag, BooleanSupplier add) {
        auditedMethodRunner.runWhenChanged(KB_ITEM_TAG_ADD, kbTargetTypeOf(item), itemId, tagDetails(tagId, tag), add);
    }

    private static Map<String, Object> tagDetails(String tagId, Tag tag) {
        Map<String, Object> details = new HashMap<>(Map.of(TAG_IDS.getKey(), List.of(tagId)));
        if (tag != null) {
            details.put(TAG_KEYS.getKey(), List.of(tag.getKey()));
        }
        return details;
    }

    public void removeKbItemTag(String itemId, KnowledgeBaseItem item, String tagId, Tag tag,
                                BooleanSupplier remove) {
        AuditTargetType targetType = kbTargetTypeOf(item);
        Map<String, Object> details = tagDetails(tagId, tag);
        auditedMethodRunner.runWhenChanged(KB_ITEM_TAG_REMOVE, targetType, itemId, details, remove);
    }

    public void recordKbAttachmentsAdded(String articleId, List<KnowledgeBaseItemAttachment> saved) {
        if (saved.isEmpty()) {
            return;
        }
        List<String> ids = saved.stream().map(KnowledgeBaseItemAttachment::getId).toList();
        List<String> fileNames = saved.stream().map(KnowledgeBaseItemAttachment::getFileName).toList();
        auditRecorder.record(AuditEntry.builder()
                .action(KB_ATTACHMENT_ADD)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(articleId)
                .details(Map.of(ATTACHMENT_IDS.getKey(), ids, FILE_NAMES.getKey(), fileNames))
                .build());
    }

    public void recordKbAttachmentMoveFailed(String articleId, TempAttachment temp, Exception failure) {
        auditRecorder.recordFailure(AuditEntry.builder()
                .action(KB_ATTACHMENT_ADD)
                .targetId(articleId)
                .details(Map.of(FILE_NAMES.getKey(), List.of(temp.getFileName()))), failure);
    }

    public DispatchResponse cancelExecution(String machineId, String executionId, Supplier<String> executionRowId,
                                            Supplier<DispatchResponse> cancel) {
        Map<String, Object> details = Map.of(EXECUTION_IDS.getKey(), List.of(executionId),
                MACHINE_IDS.getKey(), List.of(machineId));
        AuditCall auditCall = AuditCall.of(EXECUTION_CANCEL, null, details)
                .withTargetIdBeforeCall(executionRowId)
                .withCompare(false)
                .withTargetNameOf(_ -> executionId)
                .withDeviceIdOf(_ -> machineId);
        return auditedMethodRunner.run(auditCall, cancel::get);
    }

    public record ScriptRun(DispatchResponse response, List<String> machineIds, ScriptResponse script) {
    }

    public DispatchResponse runScript(RunScriptInput input, ExecutionSource source, Supplier<ScriptRun> dispatch) {
        AuditCall auditCall = auditCallOfRun(input.getScriptId(), List.of(input.getMachineId()),
                input.getPrivilegeLevel(), source, input.getEnvVars(), Map.of(),
                run -> detailsOfRun(run, input.getEnvVars(), input.getArgs()));
        return auditedMethodRunner.run(auditCall, dispatch::get).response();
    }

    private static AuditCall auditCallOfRun(String scriptId, List<String> machineIds, PrivilegeLevel privilegeLevel,
                                            ExecutionSource source, List<ScriptEnvVarInput> envVars,
                                            Map<String, Object> draft,
                                            Function<ScriptRun, Map<String, Object>> runDetails) {
        Map<String, Object> asked = new HashMap<>(draft);
        asked.put(MACHINE_IDS.getKey(), machineIds);
        asked.put(PRIVILEGE_LEVEL.getKey(), privilegeLevel);
        asked.put(SOURCE.getKey(), source);
        return AuditCall.of(SCRIPT_RUN, scriptId)
                .withCompare(false)
                .withDeviceIdOf(result -> onlyDevice(result instanceof ScriptRun run ? run.machineIds() : machineIds))
                .withDetailsFromResult(result -> {
                    Map<String, Object> details = new HashMap<>(asked);
                    details.putAll(result instanceof ScriptRun run
                            ? runDetails.apply(run)
                            : Map.of(ENV_VAR_NAMES.getKey(), overriddenEnvVarNames(null, envVars)));
                    return details;
                });
    }

    private static String onlyDevice(List<String> machineIds) {
        return machineIds.size() == 1 ? machineIds.getFirst() : null;
    }

    private static List<String> overriddenEnvVarNames(List<ScriptEnvVarInput> stored, List<ScriptEnvVarInput> asked) {
        if (asked == null) {
            return List.of();
        }
        Map<String, ScriptEnvVarInput> storedByName = stored == null ? Map.of() : stored.stream()
                .collect(Collectors.toMap(ScriptEnvVarInput::getName, Function.identity(), (_, last) -> last));
        return asked.stream()
                .filter(envVar -> envVar.getName() != null && !(envVar.isSecret() && envVar.getValue() == null))
                .filter(envVar -> overrides(storedByName.get(envVar.getName()), envVar))
                .map(ScriptEnvVarInput::getName)
                .distinct()
                .toList();
    }

    private static boolean overrides(ScriptEnvVarInput stored, ScriptEnvVarInput asked) {
        return stored == null || stored.isSecret() != asked.isSecret()
                || !Objects.equals(stored.getValue(), asked.getValue());
    }

    private static Map<String, Object> detailsOfRun(ScriptRun run, List<ScriptEnvVarInput> envVars, List<String> args) {
        ScriptResponse script = run.script();
        Map<String, Object> details = new HashMap<>();
        details.put(EXECUTION_IDS.getKey(), List.of(run.response().getExecutionId()));
        details.put(ENV_VAR_NAMES.getKey(), overriddenEnvVarNames(script.getEnvVars(), envVars));
        boolean argsOverridden = args != null && !ScriptArgsTokenizer.tokenize(args)
                .equals(ScriptArgsTokenizer.tokenize(Objects.requireNonNullElse(script.getDefaultArgs(), List.of())));
        details.put(ARGS_OVERRIDDEN.getKey(), argsOverridden ? true : null);
        return details;
    }

    public DispatchResponse batchRunScript(BatchRunScriptInput input, ExecutionSource source,
                                           Supplier<ScriptRun> dispatch) {
        AuditCall auditCall = auditCallOfRun(input.getScriptId(), input.getMachineIds(), input.getPrivilegeLevel(),
                source, input.getEnvVars(), draftDetails(input), run -> batchDetailsOfRun(run, input));
        return auditedMethodRunner.run(auditCall, dispatch::get).response();
    }

    private static Map<String, Object> draftDetails(BatchRunScriptInput input) {
        Map<String, Object> details = new HashMap<>();
        if (StringUtils.hasText(input.getScriptBody())) {
            details.put(UNSAVED_DRAFT.getKey(), true);
            details.put(SHELL.getKey(), input.getShell());
        }
        return details;
    }

    private static Map<String, Object> batchDetailsOfRun(ScriptRun run, BatchRunScriptInput input) {
        Map<String, Object> details = detailsOfRun(run, input.getEnvVars(), input.getArgs());
        if (StringUtils.hasText(input.getScriptBody())) {
            details.put(SHELL.getKey(), run.script().getShell());
        }
        return details;
    }

    public record ScheduleRun(DispatchResponse response, List<String> machineIds, List<String> scriptIds) {
    }

    public DispatchResponse runSchedule(String scheduleId, Supplier<ScheduleRun> dispatch) {
        AuditCall auditCall = AuditCall.of(SCRIPT_SCHEDULE_RUN, scheduleId)
                .withCompare(false)
                .withDeviceIdOf(result -> result instanceof ScheduleRun run ? onlyDevice(run.machineIds()) : null)
                .withDetailsFromResult(result -> result instanceof ScheduleRun run ? scheduleRunDetails(run) : Map.of());
        return auditedMethodRunner.run(auditCall, dispatch::get).response();
    }

    private static Map<String, Object> scheduleRunDetails(ScheduleRun run) {
        return Map.of(EXECUTION_IDS.getKey(), List.of(run.response().getExecutionId()),
                MACHINE_IDS.getKey(), run.machineIds(), SCRIPT_IDS.getKey(), run.scriptIds());
    }

    public void recordScriptTagChanges(String scriptId, Set<String> before, Set<String> after,
                                       Function<List<String>, List<Tag>> tagsById) {
        List<String> added = after.stream().filter(tagId -> !before.contains(tagId)).toList();
        List<String> removed = before.stream().filter(tagId -> !after.contains(tagId)).toList();
        if (added.isEmpty() && removed.isEmpty()) {
            return;
        }
        List<String> changedTagIds = Stream.of(added, removed).flatMap(Collection::stream).toList();
        Map<String, String> keys = tagsById.apply(changedTagIds).stream()
                .collect(Collectors.toMap(Tag::getId, Tag::getKey));
        List<AuditEntry> entries = Stream.concat(
                        added.stream().map(tagId -> tagEntry(SCRIPT_TAG_ADD, scriptId, tagId, keys.get(tagId))),
                        removed.stream().map(tagId -> tagEntry(SCRIPT_TAG_REMOVE, scriptId, tagId, keys.get(tagId))))
                .toList();
        auditRecorder.recordAll(entries);
    }

    private static AuditEntry tagEntry(AuditAction action, String scriptId, String tagId, String tagKey) {
        Map<String, Object> details = new HashMap<>(Map.of(TAG_IDS.getKey(), List.of(tagId)));
        if (tagKey != null) {
            details.put(TAG_KEYS.getKey(), List.of(tagKey));
        }
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(scriptId)
                .details(details)
                .build();
    }

    public static final class BundleSubmit {

        private final Map<String, Object> details = new HashMap<>();

        public void settingsChosen(PackageUpdateSettings updateSettings, SoftwareAutoUpdate autoUpdate) {
            details.putAll(settingsDetails(updateSettings));
            details.put(AUTO_UPDATE.getKey(), autoUpdate != null && autoUpdate.isEnabled() ? true : null);
        }

        public void scheduled(List<SoftwareBundlePackage> packages) {
            details.put(PACKAGES.getKey(), packageNamesOf(packages));
        }

        public void sent(List<SoftwareBundlePackage> packages, List<String> executionIds) {
            details.put(PACKAGES.getKey(), packageNamesOf(packages));
            details.put(EXECUTION_IDS.getKey(), executionIds);
        }
    }

    public SoftwareBundleResponse submitBundle(SubmitSoftwareBundleInput input, List<String> machineIds,
                                               Function<BundleSubmit, SoftwareBundleResponse> submit) {
        BundleSubmit submitted = new BundleSubmit();
        Map<String, Object> details = submitted.details;
        details.putAll(askedDetailsOf(input, machineIds));
        return auditedMethodRunner.run(auditCallOfSubmit(input, machineIds, details), () -> submit.apply(submitted));
    }

    private static Map<String, Object> askedDetailsOf(SubmitSoftwareBundleInput input, List<String> machineIds) {
        Map<String, Object> details = new HashMap<>();
        details.put(BUNDLE_IDS.getKey(), List.of(input.getId()));
        if (input.getSchedule() != null) {
            details.put(SOFTWARE_ACTION.getKey(), input.getAction());
        }
        details.put(MACHINE_IDS.getKey(), machineIds);
        details.put(PACKAGES.getKey(), input.getPackages().stream()
                .map(softwarePackage -> hasText(softwarePackage.getPackageName())
                        ? softwarePackage.getPackageName() : softwarePackage.getSoftwareId())
                .filter(Objects::nonNull)
                .toList());
        return details;
    }

    private static AuditCall auditCallOfSubmit(SubmitSoftwareBundleInput input, List<String> machineIds,
                                               Map<String, Object> details) {
        if (input.getSchedule() != null) {
            return AuditCall.of(SOFTWARE_SCHEDULE_CREATE, null, details)
                    .withCompare(false)
                    .withTargetNameOf(_ -> input.getSchedule().getName())
                    .withTargetIdInResult(true)
                    .withTargetIdFromResult(result -> ((SoftwareBundleResponse) result).getScheduleId())
                    .withDetailsFromResult(submitted -> submitted == null
                            ? withAskedTiming(details, input.getSchedule()) : details);
        }
        String machineId = machineIds.size() == 1 ? machineIds.getFirst() : null;
        AuditAction action = switch (input.getAction()) {
            case INSTALL -> SOFTWARE_INSTALL;
            case UPDATE -> SOFTWARE_UPDATE;
            case ADOPT -> SOFTWARE_ADOPT;
        };
        return AuditCall.of(action, machineId, details).withCompare(false);
    }

    private static Map<String, Object> withAskedTiming(Map<String, Object> details, SoftwareBundleScheduleInput schedule) {
        details.put(START_AT.getKey(), schedule.getStartAt());
        details.put(REPEAT.getKey(), schedule.getRepeat());
        return details;
    }

    private static List<String> packageNamesOf(List<SoftwareBundlePackage> packages) {
        return packages.stream()
                .map(bundlePackage -> ObjectUtils.firstNonNull(bundlePackage.getPackageName(),
                        bundlePackage.getSoftwareId()))
                .filter(Objects::nonNull)
                .toList();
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

        public void packageChosen(String packageName) {
            details.put(PACKAGES.getKey(), List.of(packageName));
        }

        public void sent(List<String> targets, String executionId) {
            details.put(MACHINE_IDS.getKey(), targets);
            details.put(EXECUTION_IDS.getKey(), List.of(executionId));
        }
    }

    public List<String> adoptSoftware(String softwareId, List<String> machineIds,
                                      Function<SoftwareAdopt, List<String>> adopt) {
        SoftwareAdopt adoption = new SoftwareAdopt();
        Map<String, Object> details = adoption.details;
        details.put(SOFTWARE_IDS.getKey(), List.of(softwareId));
        details.put(MACHINE_IDS.getKey(), machineIds);
        AuditCall auditCall = AuditCall.of(SOFTWARE_ADOPT, onlyMachineOf(machineIds), details)
                .withCompare(false)
                .withTargetIdFromResult(targets -> onlyMachineOf((List<?>) targets));
        return auditedMethodRunner.run(auditCall, () -> adopt.apply(adoption));
    }

    private static String onlyMachineOf(List<?> targets) {
        return targets.size() == 1 ? (String) targets.getFirst() : null;
    }

    public void recordSoftwareScheduleDevicesChanged(String scheduleId, ScheduleDeviceChange change) {
        if (change.isEmpty()) {
            return;
        }
        auditRecorder.record(AuditEntry.builder()
                .action(SOFTWARE_SCHEDULE_DEVICES_SET)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(scheduleId)
                .details(Map.of(ADDED.getKey(), change.added(), REMOVED.getKey(), change.removed()))
                .build());
    }

    public Ticket transitionTicket(TransitionTicketInput input, Supplier<Ticket> transition) {
        Map<String, Object> details = new HashMap<>();
        details.put(TO_STATUS_ID.getKey(), input.getToStatusId());
        details.put(REASON.getKey(), input.getReason());
        details.put(REOPEN_REASON.getKey(), input.getReopenReason());
        return auditedMethodRunner.run(TICKET_STATUS_CHANGE, input.getTicketId(), details, transition);
    }

    public void recordTicketsArchived(List<Ticket> archivedTickets, TicketStatusDefinition archived) {
        List<AuditEntry> events = archivedTickets.stream()
                .map(ticket -> archiveEventOf(ticket, archived))
                .toList();
        auditRecorder.recordAllWithoutLoadingTargets(events);
    }

    private static AuditEntry archiveEventOf(Ticket ticket, TicketStatusDefinition archived) {
        return AuditEntry.builder()
                .action(TICKET_STATUS_CHANGE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(ticket.getId())
                .targetName(OssAuditTargets.ticketName(ticket))
                .organizationId(ticket.getOrganizationId())
                .deviceId(ticket.getDeviceId())
                .changes(Map.of(STATUS_ID.getKey(), new AuditChange(ticket.getStatusId(), archived.getId()),
                        STATUS_KIND.getKey(),
                        new AuditChange(kindName(ticket.getStatusKind()), kindName(archived.getKind()))))
                .build();
    }

    private static String kindName(TicketStatusKind kind) {
        return kind == null ? null : kind.name();
    }

    public void recordTicketsMovedToStatus(List<Ticket> moved, TicketStatusDefinition replacement) {
        List<AuditEntry> events = moved.stream()
                .map(ticket -> statusChangeEventOf(ticket, replacement))
                .toList();
        auditRecorder.recordAllWithoutLoadingTargets(events);
    }

    private static AuditEntry statusChangeEventOf(Ticket ticket, TicketStatusDefinition replacement) {
        Map<String, AuditChange> changes = new HashMap<>();
        changes.put(STATUS_ID.getKey(), new AuditChange(ticket.getStatusId(), replacement.getId()));
        if (ticket.getStatusKind() != replacement.getKind()) {
            changes.put(STATUS_KIND.getKey(),
                    new AuditChange(kindName(ticket.getStatusKind()), kindName(replacement.getKind())));
        }
        return AuditEntry.builder()
                .action(TICKET_STATUS_CHANGE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(ticket.getId())
                .targetName(OssAuditTargets.ticketName(ticket))
                .organizationId(ticket.getOrganizationId())
                .deviceId(ticket.getDeviceId())
                .changes(changes)
                .build();
    }

    public TicketNote updateTicketNote(TicketNote note, String content, Supplier<TicketNote> update) {
        boolean changed = !content.equals(note.getContent());
        AuditCall auditCall = AuditCall.of(TICKET_NOTE_UPDATE, note.getTicketId(),
                        Map.of(NOTE_IDS.getKey(), List.of(note.getId())))
                .withCompare(false)
                .withStoreIf(_ -> changed);
        return auditedMethodRunner.run(auditCall, update::get);
    }

    public void deleteTicketNote(TicketNote note, Runnable delete) {
        Map<String, Object> details = Map.of(NOTE_IDS.getKey(), List.of(note.getId()));
        AuditCall auditCall = AuditCall.of(TICKET_NOTE_DELETE, TICKET, note.getTicketId(), details).withCompare(false);
        auditedMethodRunner.runWithoutResult(auditCall, delete);
    }

    public void recordTicketAssigneeChange(String ticketId, String assigneeId, String assigneeBefore,
                                           String assigneeNameBefore, Ticket saved) {
        if (Objects.equals(assigneeBefore, saved.getAssignedTo())) {
            return;
        }
        auditRecorder.record(AuditEntry.builder()
                .action(TICKET_ASSIGN)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(ticketId)
                .details(Map.of(ASSIGNEE_ID.getKey(), assigneeId))
                .changes(Map.of(ASSIGNED_TO.getKey(), new AuditChange(assigneeBefore, saved.getAssignedTo()),
                        ASSIGNED_NAME.getKey(), new AuditChange(assigneeNameBefore, saved.getAssignedName())))
                .build());
    }

    public void autoAssignTicket(String ticketId, String adminId, Runnable assign) {
        Map<String, Object> details = Map.of(ASSIGNEE_ID.getKey(), adminId, VIA.getKey(), AuditVia.DIRECT_MODE.getValue());
        auditedMethodRunner.run(TICKET_ASSIGN, ticketId, details, assign);
    }

    public boolean addTicketTag(String ticketId, String tagId, Tag tag, BooleanSupplier add) {
        return auditedMethodRunner.runWhenChanged(TICKET_TAG_ADD, TICKET, ticketId, tagDetails(tagId, tag), add);
    }

    public boolean removeTicketTag(String ticketId, String tagId, Tag tag, BooleanSupplier remove) {
        return auditedMethodRunner.runWhenChanged(TICKET_TAG_REMOVE, TICKET, ticketId, tagDetails(tagId, tag), remove);
    }

    public void recordTicketTagAdded(String ticketId, String tagId, Tag tag) {
        recordTicketTagChange(TICKET_TAG_ADD, ticketId, tagId, tag);
    }

    private void recordTicketTagChange(AuditAction action, String ticketId, String tagId, Tag tag) {
        auditRecorder.record(AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(ticketId)
                .details(tagDetails(tagId, tag))
                .build());
    }

    public void recordTicketTagRemoved(String ticketId, String tagId, Tag tag) {
        recordTicketTagChange(TICKET_TAG_REMOVE, ticketId, tagId, tag);
    }

    public void recordToolCredentialViews(List<IntegratedTool> tools) {
        auditRecorder.recordAll(ToolCredentialParts.views(tools));
    }
}
