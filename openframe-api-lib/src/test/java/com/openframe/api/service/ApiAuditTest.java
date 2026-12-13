package com.openframe.api.service;

import com.google.cloud.storage.StorageException;
import com.openframe.api.dto.knowledgebase.UpdateArticleCommand;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.dto.rmm.script.BatchRunScriptInput;
import com.openframe.api.dto.rmm.script.RunScriptInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleScheduleInput;
import com.openframe.api.dto.rmm.software.SoftwarePackageInput;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.dto.rmm.software.SubmitSoftwareBundleInput;
import com.openframe.api.dto.rmm.software.TurnOnSoftwareAutoUpdateInput;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.ApiAudit.AttachmentResult;
import com.openframe.api.service.ApiAudit.ScheduleRun;
import com.openframe.api.service.ApiAudit.ScriptRun;
import com.openframe.api.service.rmm.schedule.ScheduleDeviceChange;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.knowledgebase.KnowledgeBaseArticleStatus;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemAttachment;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemType;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdate;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.document.ticket.TempAttachment;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditEntry.AuditEntryBuilder;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.EXECUTION_CANCEL;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_PUBLISH;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_UNARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_DELETE;
import static com.openframe.data.document.audit.AuditAction.KB_FOLDER_RENAME;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_MOVE;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.LINK_DELETE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_SET;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_ASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_DELETE;
import static com.openframe.data.document.audit.AuditAction.TICKET_STATUS_CHANGE;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.rmm.script.ExecutionSource.AI_ASSISTANT;
import static com.openframe.data.document.rmm.script.ExecutionSource.MANUAL;
import static com.openframe.data.document.rmm.script.PrivilegeLevel.ADMIN;
import static com.openframe.data.document.rmm.script.ScriptShell.BASH;
import static com.openframe.data.document.rmm.script.ScriptShell.POWERSHELL;
import static com.openframe.data.document.tag.TagEntityType.KNOWLEDGE_ARTICLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiAuditTest {

    private static final AssignmentItemType ARTICLE = AssignmentItemType.KNOWLEDGE_ARTICLE;
    private static final Map<String, Object> REMOVED_TAG_DETAILS =
            Map.of("tagIds", List.of("tag-9"), "tagKeys", List.of("urgent"));
    private static final Tag KB_TAG = Tag.builder().id("tag-1").key("env").build();
    private static final DispatchResponse DISPATCHED = DispatchResponse.builder().executionId("exec-1").build();
    private static final Tag URGENT_TAG = Tag.builder().id("tag-1").key("urgent").build();
    private static final Map<String, Object> URGENT_TAG_DETAILS =
            Map.of("tagIds", List.of("tag-1"), "tagKeys", List.of("urgent"));
    private static final Instant NIGHTLY_START = Instant.parse("2026-09-15T02:00:00Z");
    private static final DeviceNotFoundException DEVICE_NOT_FOUND =
            new DeviceNotFoundException("Machine not found: machine-1");

    @Mock
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private AuditRecorder auditRecorder;
    @Captor
    private ArgumentCaptor<List<AuditEntry>> entriesCaptor;
    @Captor
    private ArgumentCaptor<AuditEntry> entryCaptor;
    @Captor
    private ArgumentCaptor<AuditEntryBuilder> failedEntryCaptor;
    @Captor
    private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks
    private ApiAudit apiAudit;

    @Test
    void assignItem_linkedToACustomer_eventFiledUnderThatCustomer() {
        // execution
        apiAudit.assignItem(ARTICLE, "a1", AssignmentTargetType.ORGANIZATION, "o1", "Dunder Mifflin", () -> null);

        // verifications
        assertThat(runCall())
                .returns(true, AuditCall::ignoresTargetOrganizationAndDevice)
                .returns("o1", call -> call.organizationIdOf().apply(null))
                .returns(null, call -> call.deviceIdOf().apply(null));
    }

    @Test
    void assignItem_linkedToADevice_eventFiledUnderThatDevice() {
        // execution
        apiAudit.assignItem(ARTICLE, "a1", AssignmentTargetType.DEVICE, "m1", "Reception PC", () -> null);

        // verifications
        assertThat(runCall())
                .returns(true, AuditCall::ignoresTargetOrganizationAndDevice)
                .returns(null, call -> call.organizationIdOf().apply(null))
                .returns("m1", call -> call.deviceIdOf().apply(null));
    }

    @Test
    void assignItem_linkedToATicket_eventKeepsTheCustomerAndDeviceOfTheItem() {
        // execution
        apiAudit.assignItem(ARTICLE, "a1", AssignmentTargetType.TICKET, "t1", "42", () -> null);

        // verifications
        assertThat(runCall().ignoresTargetOrganizationAndDevice()).isFalse();
    }

    @Test
    void assignItem_articleLinked_eventTargetsTheArticle() {
        // execution
        apiAudit.assignItem(ARTICLE, "a1", AssignmentTargetType.ORGANIZATION, "o1", "Dunder Mifflin", () -> null);

        // verifications
        assertThat(runCall().targetType()).isEqualTo(AuditTargetType.KB_ARTICLE);
    }

    @Test
    void unassignItem_link_storesADeleteEventForThatTarget() {
        // execution
        apiAudit.unassignItem(ARTICLE, "a1", AssignmentTargetType.ORGANIZATION, "o1", "Customer o1", () -> {
        });

        // verifications
        ArgumentCaptor<AuditCall> call = ArgumentCaptor.forClass(AuditCall.class);
        verify(auditedMethodRunner).runWithoutResult(call.capture(), any());
        assertThat(call.getValue())
                .returns(LINK_DELETE, AuditCall::action)
                .returns(List.of("o1"), event -> event.detailsFromResult().apply(null).get("targetIds"));
    }

    @Test
    void openAuditEvent_notFound_storesTheRefusalUnderNoCustomer() {
        // execution
        apiAudit.openAuditEvent("event-1", () -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.organizationIdOf().apply(null)).isNull();
        assertThat(call.deviceIdOf().apply(null)).isNull();
        assertThat(call.detailsFromResult().apply(null)).isEmpty();
    }

    @Test
    void createTag_caseVariantExists_refusalNamedByTheAskedKey() {
        // execution
        apiAudit.createTag("Printers", KNOWLEDGE_ARTICLE, "Office printers", "#FF8800", () -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("Printers");
    }

    @Test
    void updateTag_keyTakenByAnotherTag_refusalKeepsTheEntityTypeAndTheAskedValues() {
        // setup
        auditRunsTheWork();
        Tag tag = Tag.builder().id("tag-1").key("NewTag").entityType(KNOWLEDGE_ARTICLE).build();
        ConflictException taken = new ConflictException("Tag with key 'Printers' already exists");

        // execution
        assertThatThrownBy(() -> apiAudit.updateTag("tag-1", "Printers", "Office printers", "#FF8800", () -> tag,
                _ -> {
                    throw taken;
                }))
                .isSameAs(taken);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "entityType", KNOWLEDGE_ARTICLE, "key", "Printers", "description", "Office printers",
                "color", "#FF8800"));
    }

    @Test
    void updateTag_saved_detailsHoldOnlyTheEntityType() {
        // setup
        auditRunsTheWork();
        Tag tag = Tag.builder().id("tag-1").key("NewTag").entityType(KNOWLEDGE_ARTICLE).build();

        // execution
        Tag updated = apiAudit.updateTag("tag-1", null, "Office printers", "#FF8800", () -> tag, saved -> saved);

        // verifications
        assertThat(runCall().detailsFromResult().apply(updated))
                .containsExactlyInAnyOrderEntriesOf(Map.of("entityType", KNOWLEDGE_ARTICLE));
    }

    @Test
    void recordTagRemovals_ticketTag_oneRemovalEventPerTicket() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.TICKET), List.of("ticket-1", "ticket-2"), _ -> List.of());

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetType,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple(TICKET_TAG_REMOVE, SUCCESS, AuditTargetType.TICKET, "ticket-1", REMOVED_TAG_DETAILS),
                        tuple(TICKET_TAG_REMOVE, SUCCESS, AuditTargetType.TICKET, "ticket-2", REMOVED_TAG_DETAILS));
    }

    @Test
    void recordTagRemovals_scriptTag_scriptRemovalEvents() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.SCRIPT), List.of("script-1"), _ -> List.of());

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(SCRIPT_TAG_REMOVE, AuditTargetType.SCRIPT, "script-1"));
    }

    @Test
    void recordTagRemovals_knowledgeBaseItemGone_removalEventOnlyForTheRemainingItem() {
        // setup
        KnowledgeBaseItem folder = KnowledgeBaseItem.builder().id("folder-1").type(KnowledgeBaseItemType.FOLDER).build();
        Map<List<String>, List<KnowledgeBaseItem>> stored = Map.of(List.of("folder-1", "folder-gone"), List.of(folder));

        // execution
        apiAudit.recordTagRemovals(removedTag(KNOWLEDGE_ARTICLE), List.of("folder-1", "folder-gone"), stored::get);

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(KB_ITEM_TAG_REMOVE, AuditTargetType.KB_FOLDER, "folder-1"));
    }

    @Test
    void recordTagRemovals_deviceTag_noChildEvents() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.DEVICE), List.of("m-1"), _ -> List.of());

        // verifications
        verify(auditRecorder).recordAll(List.of());
    }

    @Test
    void recordScheduleRemovals_deletedDeviceWasOnSchedules_recordsItsRemovalFromThem() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("m-del");

        // execution
        apiAudit.recordScheduleRemovals(new LifecycleChange(machine, List.of("schedule-1"), List.of()));

        // verifications
        verify(auditRecorder).recordAll(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .singleElement()
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId)
                .containsExactly(AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE, "schedule-1");
    }

    @Test
    void downloadKbAttachment_attachmentFound_eventTargetsItsArticleAndNamesTheFile() {
        // setup
        AttachmentResult<String> found = new AttachmentResult<>("https://download", KnowledgeBaseItemAttachment.builder()
                .id("x1")
                .itemId("article-1")
                .fileName("manual.pdf")
                .build());
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(found);

        // execution
        apiAudit.downloadKbAttachment("x1", () -> found);

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetIdFromResult().apply(found)).isEqualTo("article-1");
        assertThat(call.detailsFromResult().apply(found)).containsOnly(
                entry("attachmentIds", List.of("x1")),
                entry("fileNames", List.of("manual.pdf")));
    }

    @Test
    void deleteKbAttachment_attachmentNotFound_failedEventKeepsTheAskedId() {
        // setup
        IllegalArgumentException notFound = new IllegalArgumentException("Attachment not found: x1");
        auditRunsTheWork();

        // execution
        assertThatThrownBy(() -> apiAudit.deleteKbAttachment("x1", () -> {
            throw notFound;
        })).isSameAs(notFound);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsOnly(entry("attachmentIds", List.of("x1")));
    }

    @ParameterizedTest
    @CsvSource({"FOLDER, KB_FOLDER_RENAME", "ARTICLE, KB_ARTICLE_UPDATE"})
    void renameKbItem_itemType_renamedUnderTheActionOfItsType(KnowledgeBaseItemType type, AuditAction action) {
        // execution
        apiAudit.renameKbItem("item-1", type, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(action), eq("item-1"), any(Supplier.class));
    }

    @Test
    void archiveKbArticles_publishedArticle_recordsItsArchiveWithTheParentChange() {
        // execution
        apiAudit.archiveKbArticles(List.of(kbArticle(KnowledgeBaseArticleStatus.PUBLISHED)), "folder-3", () -> {
        });

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetName,
                        AuditEntry::getChanges)
                .containsExactly(tuple(KB_ARTICLE_ARCHIVE, "article-1", "VPN setup", Map.of(
                        "status", new AuditChange(KnowledgeBaseArticleStatus.PUBLISHED, KnowledgeBaseArticleStatus.ARCHIVED),
                        "parentId", new AuditChange("folder-3", null))));
    }

    @Test
    void archiveKbArticles_alreadyArchivedArticle_recordsOnlyItsMove() {
        // execution
        apiAudit.archiveKbArticles(List.of(kbArticle(KnowledgeBaseArticleStatus.ARCHIVED)), "folder-1", () -> {
        });

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetType,
                        AuditEntry::getChanges)
                .containsExactly(tuple(KB_ITEM_MOVE, "article-1", AuditTargetType.KB_ARTICLE,
                        Map.of("parentId", new AuditChange("folder-1", null))));
    }

    @Test
    void recordKbFolderDeleted_subFolder_recordsItsDeleteWithItsName() {
        // execution
        apiAudit.recordKbFolderDeleted(kbFolder("folder-3", "Guides"));

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(KB_FOLDER_DELETE, "folder-3", "Guides");
    }

    @Test
    void recordKbChildrenMoved_articleAndSubFolder_recordsAMoveOfEachChildWithItsType() {
        // execution
        apiAudit.recordKbChildrenMoved(List.of(kbArticle(KnowledgeBaseArticleStatus.DRAFT), kbFolder("folder-3", "Guides")),
                "folder-1", "folder-2");

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetType,
                        AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly(
                        tuple(KB_ITEM_MOVE, "article-1", AuditTargetType.KB_ARTICLE, "VPN setup",
                                Map.of("parentId", new AuditChange("folder-1", "folder-2"))),
                        tuple(KB_ITEM_MOVE, "folder-3", AuditTargetType.KB_FOLDER, "Guides",
                                Map.of("parentId", new AuditChange("folder-1", "folder-2"))));
    }

    @Test
    void updateKbArticle_folder_recordedAsAFolderRename() {
        // execution
        apiAudit.updateKbArticle(UpdateArticleCommand.builder().id("a1").name("New folder").build(),
                KnowledgeBaseItemType.FOLDER, () -> null);

        // verifications
        assertThat(runCall().action()).isEqualTo(KB_FOLDER_RENAME);
    }

    @Test
    void updateKbArticle_refused_detailsKeepTheRequestedSave() {
        // setup
        UpdateArticleCommand command = UpdateArticleCommand.builder()
                .id("a1")
                .name("New title")
                .summary("New summary")
                .parentId("f2")
                .moveToRoot(true)
                .assignedOrganizationIds(List.of("o1"))
                .attachmentTempIds(List.of("tmp1"))
                .build();

        // execution
        apiAudit.updateKbArticle(command, KnowledgeBaseItemType.ARTICLE, () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null))
                .containsEntry("name", "New title")
                .containsEntry("summary", "New summary")
                .containsEntry("parentId", "f2")
                .containsEntry("moveToRoot", true)
                .containsEntry("organizationIds", List.of("o1"))
                .containsEntry("attachmentTempIds", List.of("tmp1"));
    }

    @Test
    void updateKbArticle_saved_detailsLeaveOutTheRequestedSave() {
        // setup
        UpdateArticleCommand command = UpdateArticleCommand.builder()
                .id("a1")
                .name("New title")
                .attachmentTempIds(List.of("tmp1"))
                .build();

        // execution
        apiAudit.updateKbArticle(command, KnowledgeBaseItemType.ARTICLE, () -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(kbArticle(KnowledgeBaseArticleStatus.DRAFT))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"DRAFT, ARCHIVED, KB_ARTICLE_ARCHIVE", "ARCHIVED, DRAFT, KB_ARTICLE_UNARCHIVE",
            "DRAFT, PUBLISHED, KB_ARTICLE_PUBLISH", "PUBLISHED, DRAFT, KB_ARTICLE_UNPUBLISH"})
    void recordKbStatusAndMove_statusChanged_recordsTheStatusActionWithTheChange(KnowledgeBaseArticleStatus before,
                                                                                 KnowledgeBaseArticleStatus after,
                                                                                 AuditAction action) {
        // setup
        KnowledgeBaseItem saved = savedArticle(after, "f1");

        // execution
        apiAudit.recordKbStatusAndMove(saved, before, "f1");

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getChanges)
                .containsExactly(action, "a1", Map.of("status", new AuditChange(before, after)));
    }

    @Test
    void recordKbStatusAndMove_movedToAnotherFolder_recordsTheMoveOfTheArticle() {
        // setup
        KnowledgeBaseItem saved = savedArticle(KnowledgeBaseArticleStatus.DRAFT, "f2");

        // execution
        apiAudit.recordKbStatusAndMove(saved, KnowledgeBaseArticleStatus.DRAFT, "f1");

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getChanges)
                .containsExactly(KB_ITEM_MOVE, AuditTargetType.KB_ARTICLE,
                        Map.of("parentId", new AuditChange("f1", "f2")));
    }

    @Test
    void recordKbStatusAndMove_sameStatusAndFolder_recordsNoStatusOrMove() {
        // setup
        KnowledgeBaseItem saved = savedArticle(KnowledgeBaseArticleStatus.PUBLISHED, "f1");

        // execution
        apiAudit.recordKbStatusAndMove(saved, KnowledgeBaseArticleStatus.PUBLISHED, "f1");

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordKbAttachmentsDeleted_attachmentDeleted_recordsTheDeletedFiles() {
        // execution
        apiAudit.recordKbAttachmentsDeleted("a1", List.of(savedAttachment("x1", "old.pdf")));

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getDetails)
                .containsExactly(KB_ATTACHMENT_DELETE,
                        Map.of("attachmentIds", List.of("x1"), "fileNames", List.of("old.pdf")));
    }

    @Test
    void changeKbArticleStatus_archivedArticlePublished_publishedUnderUnarchive() {
        // execution
        apiAudit.changeKbArticleStatus("item-1", KnowledgeBaseArticleStatus.ARCHIVED,
                KnowledgeBaseArticleStatus.PUBLISHED, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(KB_ARTICLE_UNARCHIVE), eq("item-1"), any(Supplier.class));
    }

    @Test
    void changeKbArticleStatus_itemWithoutStatusPublished_publishedUnderPublish() {
        // execution
        apiAudit.changeKbArticleStatus("item-1", null, KnowledgeBaseArticleStatus.PUBLISHED, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(KB_ARTICLE_PUBLISH), eq("item-1"), any(Supplier.class));
    }

    @Test
    void moveKbItem_toTheRoot_auditedWithNoParent() {
        // execution
        apiAudit.moveKbItem("item-1", kbFolder("item-1", "Docs"), null, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(KB_ITEM_MOVE), eq(AuditTargetType.KB_FOLDER), eq("item-1"),
                eq(Collections.singletonMap("parentId", null)), any(Supplier.class));
    }

    @Test
    void addKbItemTag_unknownTag_refusalAuditedWithTheTagIdOnly() {
        // setup
        KnowledgeBaseItem article = KnowledgeBaseItem.builder().id("article-1").type(KnowledgeBaseItemType.ARTICLE).build();

        // execution
        apiAudit.addKbItemTag("article-1", article, "tag-unknown", null, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(KB_ITEM_TAG_ADD), eq(AuditTargetType.KB_ARTICLE), eq("article-1"),
                eq(Map.of("tagIds", List.of("tag-unknown"))), any());
    }

    @Test
    void addKbItemTag_missingItem_refusalAuditedWithTheTagKey() {
        // execution
        apiAudit.addKbItemTag("article-1", null, "tag-1", KB_TAG, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(KB_ITEM_TAG_ADD), eq(AuditTargetType.KB_ARTICLE), eq("article-1"),
                eq(Map.of("tagIds", List.of("tag-1"), "tagKeys", List.of("env"))), any());
    }

    @Test
    void addKbItemTag_folder_recordedAgainstTheFolder() {
        // setup
        KnowledgeBaseItem folder = KnowledgeBaseItem.builder().id("article-1").type(KnowledgeBaseItemType.FOLDER).build();

        // execution
        apiAudit.addKbItemTag("article-1", folder, "tag-1", KB_TAG, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(KB_ITEM_TAG_ADD), eq(AuditTargetType.KB_FOLDER), eq("article-1"),
                eq(Map.of("tagIds", List.of("tag-1"), "tagKeys", List.of("env"))), any());
    }

    @Test
    void removeKbItemTag_itemAlreadyGone_recordedAgainstAnArticle() {
        // execution
        apiAudit.removeKbItemTag("article-1", null, "tag-1", null, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(KB_ITEM_TAG_REMOVE), eq(AuditTargetType.KB_ARTICLE),
                eq("article-1"), eq(Map.of("tagIds", List.of("tag-1"))), any());
    }

    @Test
    void recordKbAttachmentsAdded_twoFilesMoved_recordsOneAddWithBothSavedIdsAndNames() {
        // execution
        apiAudit.recordKbAttachmentsAdded("article-1",
                List.of(savedAttachment("att-1", "report.pdf"), savedAttachment("att-2", "screenshot.png")));

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(KB_ATTACHMENT_ADD, SUCCESS, "article-1", Map.of(
                        "attachmentIds", List.of("att-1", "att-2"),
                        "fileNames", List.of("report.pdf", "screenshot.png")));
    }

    @Test
    void recordKbAttachmentsAdded_noFileMoved_recordsNoSuccess() {
        // execution
        apiAudit.recordKbAttachmentsAdded("article-1", List.of());

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordKbAttachmentMoveFailed_fileFailsToMove_recordsAFailedAddWithItsFileName() {
        // setup
        TempAttachment neverUploaded = TempAttachment.builder().id("tmp-missing").fileName("never-uploaded.pdf").build();
        StorageException moveFailure = new StorageException(404, "No such object: temp/tmp-missing/never-uploaded.pdf");

        // execution
        apiAudit.recordKbAttachmentMoveFailed("article-1", neverUploaded, moveFailure);

        // verifications
        verify(auditRecorder).recordFailure(failedEntryCaptor.capture(), eq(moveFailure));
        assertThat(failedEntryCaptor.getValue().build())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(KB_ATTACHMENT_ADD, "article-1", Map.of("fileNames", List.of("never-uploaded.pdf")));
    }

    @Test
    void cancelExecution_recordsTheCancelAgainstThatMachinesExecutionRow() {
        // execution
        apiAudit.cancelExecution("machine-abc", "exec-abc-123", () -> "row-1", () -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.action()).isEqualTo(EXECUTION_CANCEL);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("row-1");
        assertThat(call.deviceIdOf().apply(null)).isEqualTo("machine-abc");
    }

    @Test
    void cancelExecution_commandRun_recordsTheCancelAgainstTheCommandRow() {
        // execution
        apiAudit.cancelExecution("machine-abc", "exec-abc-123", () -> "command-row-1", () -> null);

        // verifications
        assertThat(runCall().targetIdBeforeCall().get()).isEqualTo("command-row-1");
    }

    @Test
    void cancelExecution_runRowFound_targetsWhatTheLookupAnswers() {
        // execution
        apiAudit.cancelExecution("machine-1", "exec-1", () -> "script-row-1", () -> null);

        // verifications
        assertThat(runCall().targetIdBeforeCall().get()).isEqualTo("script-row-1");
    }

    @Test
    void runScript_varsSentBackUntouched_storesNoVarNames() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(List.of(envVar("REGION", "eu", false), envVar("TOKEN", null, true)), null),
                MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of());
    }

    @Test
    void runScript_oneVarChanged_storesOnlyThatVarName() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(List.of(envVar("REGION", "us", false), envVar("TOKEN", null, true)), null),
                MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of("REGION"));
    }

    @Test
    void runScript_storedVarNamedTwice_comparedWithTheLastOne() {
        // setup
        ScriptRun run = new ScriptRun(DISPATCHED, List.of("machine-1"), ScriptResponse.builder()
                .id("script-1")
                .envVars(List.of(envVar("REGION", "eu", false), envVar("REGION", "us", false)))
                .build());

        // execution
        apiAudit.runScript(runInput(List.of(envVar("REGION", "us", false)), null), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of());
    }

    @Test
    void runScript_argsSameAsDefaults_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(null, List.of("-a")), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_otherArgs_storesArgsOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(null, List.of("-b")), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", true);
    }

    @ParameterizedTest
    @MethodSource("varsDifferingFromStored")
    void runScript_varDiffersFromStored_storesItsName(ScriptEnvVarInput asked, String expectedName) {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(List.of(asked), null), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("envVarNames", List.of(expectedName));
    }

    static Stream<Arguments> varsDifferingFromStored() {
        return Stream.of(
                Arguments.of(envVar("REGION", "eu", true), "REGION"),
                Arguments.of(envVar("CITY", "Paris", false), "CITY"));
    }

    @Test
    void runScript_noArgs_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.runScript(runInput(null, null), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_emptyArgsAndNoDefaultArgs_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(null);

        // execution
        apiAudit.runScript(runInput(null, List.of()), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_argsSplitDifferentlyFromDefaults_storesArgsNotOverridden() {
        // setup
        ScriptRun run = scriptRun(List.of("-Name", "value"));

        // execution
        apiAudit.runScript(runInput(null, List.of("-Name value")), MANUAL, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).containsEntry("argsOverridden", null);
    }

    @Test
    void runScript_refused_keepsTheAskedRun() {
        // setup
        RunScriptInput input = runInput(List.of(envVar("REGION", "eu", false), envVar("TOKEN", null, true)), null);
        auditRunsTheWork();

        // execution
        assertThatThrownBy(() -> apiAudit.runScript(input, MANUAL, () -> {
            throw DEVICE_NOT_FOUND;
        })).isSameAs(DEVICE_NOT_FOUND);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).isEqualTo(Map.of("machineIds", List.of("machine-1"),
                "privilegeLevel", ADMIN, "source", MANUAL, "envVarNames", List.of("REGION")));
    }

    @Test
    void runScript_refused_storesTheAskedDevice() {
        // setup
        RunScriptInput input = runInput(null, null);
        auditRunsTheWork();

        // execution
        assertThatThrownBy(() -> apiAudit.runScript(input, MANUAL, () -> {
            throw DEVICE_NOT_FOUND;
        })).isSameAs(DEVICE_NOT_FOUND);

        // verifications
        assertThat(runCall().deviceIdOf().apply(null)).isEqualTo("machine-1");
    }

    @Test
    void batchRunScript_draftRefused_keepsTheDraftAndItsShell() {
        // setup
        BatchRunScriptInput draft = draftRun(List.of("machine-1", "machine-2"), "Write-Output $env:REGION", POWERSHELL);
        auditRunsTheWork();

        // execution
        assertThatThrownBy(() -> apiAudit.batchRunScript(draft, AI_ASSISTANT, () -> {
            throw DEVICE_NOT_FOUND;
        })).isSameAs(DEVICE_NOT_FOUND);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null))
                .containsEntry("unsavedDraft", true)
                .containsEntry("shell", POWERSHELL);
    }

    @Test
    void batchRunScript_draftWithoutShell_storesTheScriptsShell() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.batchRunScript(draftRun(List.of("machine-1"), "du -sh /tmp", null), AI_ASSISTANT, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run))
                .containsEntry("unsavedDraft", true)
                .containsEntry("shell", BASH);
    }

    @Test
    void batchRunScript_blankDraftBody_storesNoDraft() {
        // setup
        ScriptRun run = scriptRun(List.of("-a"));

        // execution
        apiAudit.batchRunScript(draftRun(List.of("machine-1"), "  ", POWERSHELL), AI_ASSISTANT, givenDispatched(run));

        // verifications
        assertThat(storedDetails(run)).doesNotContainKeys("unsavedDraft", "shell");
    }

    @Test
    void runSchedule_archivedScript_storesOnlyTheScriptsSent() {
        // setup
        ScheduleRun run = new ScheduleRun(DISPATCHED, List.of("machine-1", "machine-2"), List.of("script-1"));
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(run);

        // execution
        apiAudit.runSchedule("schedule-1", () -> run);

        // verifications
        assertThat(runCall().detailsFromResult().apply(run)).isEqualTo(Map.of("executionIds", List.of("exec-1"),
                "machineIds", List.of("machine-1", "machine-2"), "scriptIds", List.of("script-1")));
    }

    @Test
    void runSchedule_oneDevice_storesTheDevice() {
        // setup
        ScheduleRun run = new ScheduleRun(DISPATCHED, List.of("machine-1"), List.of("script-1"));
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(run);

        // execution
        apiAudit.runSchedule("schedule-1", () -> run);

        // verifications
        assertThat(runCall().deviceIdOf().apply(run)).isEqualTo("machine-1");
    }

    @Test
    void runSchedule_twoDevices_storesNoDevice() {
        // setup
        ScheduleRun run = new ScheduleRun(DISPATCHED, List.of("machine-1", "machine-2"), List.of("script-1"));
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(run);

        // execution
        apiAudit.runSchedule("schedule-1", () -> run);

        // verifications
        assertThat(runCall().deviceIdOf().apply(run)).isNull();
    }

    @Test
    void runSchedule_refused_storesNoDetailsOrDevice() {
        // setup
        BadRequestException refused = new BadRequestException("Schedule has no assigned devices: schedule-1");
        auditRunsTheWork();

        // execution
        assertThatThrownBy(() -> apiAudit.runSchedule("schedule-1", () -> {
            throw refused;
        })).isSameAs(refused);

        // verifications
        AuditCall call = runCall();
        assertThat(call.detailsFromResult().apply(null)).isEmpty();
        assertThat(call.deviceIdOf().apply(null)).isNull();
    }

    @Test
    void recordScriptTagChanges_tagsChanged_recordsAnAddPerNewTagAndARemovePerDroppedTag() {
        // setup
        Map<List<String>, List<Tag>> stored = Map.of(List.of("t3", "t1"),
                List.of(Tag.builder().id("t3").key("region").build(), Tag.builder().id("t1").key("env").build()));

        // execution
        apiAudit.recordScriptTagChanges("script-1", Set.of("t1", "t2"), Set.of("t2", "t3"), stored::get);

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactlyInAnyOrder(
                        tuple(SCRIPT_TAG_ADD, "script-1", Map.of("tagIds", List.of("t3"), "tagKeys", List.of("region"))),
                        tuple(SCRIPT_TAG_REMOVE, "script-1", Map.of("tagIds", List.of("t1"), "tagKeys", List.of("env"))));
    }

    @Test
    void recordScriptTagChanges_sameTags_recordsNothing() {
        // execution
        apiAudit.recordScriptTagChanges("script-1", Set.of("t1", "t2"), Set.of("t1", "t2"), _ -> List.of());

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordScriptTagChanges_tagRecordNotFound_recordsTheEventWithoutTagKeys() {
        // execution
        apiAudit.recordScriptTagChanges("script-1", Set.of(), Set.of("t1"), _ -> List.of());

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getDetails)
                .containsExactly(tuple(SCRIPT_TAG_ADD, Map.of("tagIds", List.of("t1"))));
    }

    @Test
    void submitBundle_nowInstall_auditedAsSoftwareInstall() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m1", "m2"), _ -> null);

        // verifications
        assertThat(runCall().action()).isEqualTo(SOFTWARE_INSTALL);
    }

    @Test
    void submitBundle_nowUpdate_auditedAsSoftwareUpdate() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.UPDATE), List.of("m1"), _ -> null);

        // verifications
        assertThat(runCall().action()).isEqualTo(SOFTWARE_UPDATE);
    }

    @Test
    void submitBundle_scheduled_auditedAsTheCreatedSchedule() {
        // setup
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().scheduleId("s1").build();

        // execution
        apiAudit.submitBundle(nightlySlackSchedule(), List.of("m1"), _ -> response);

        // verifications
        assertThat(runCall())
                .returns(SOFTWARE_SCHEDULE_CREATE, AuditCall::action)
                .returns(true, AuditCall::targetIdInResult)
                .returns("s1", call -> call.targetIdFromResult().apply(response));
    }

    @Test
    void submitBundle_refused_keepsTheAskedPackages() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m-win"), _ -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsEntry("packages", List.of("slack"));
    }

    @Test
    void submitBundle_softwareNoPackageManages_keepsTheAskedSoftware() {
        // setup
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");
        SubmitSoftwareBundleInput input = bundleInput(SoftwareAction.INSTALL);
        input.setPackages(List.of(bySoftware));

        // execution
        apiAudit.submitBundle(input, List.of("m1"), _ -> null);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsEntry("packages", List.of("title-7"));
    }

    @Test
    void submitBundle_nowWingetUnsupportedOnTheWindowsDevice_storesOnlyTheSentPackage() {
        // setup
        auditRunsTheWork();
        SoftwareBundlePackage slack = SoftwareBundlePackage.builder()
                .packageManager(PackageManagerType.BREW).packageName("slack").build();
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().build();

        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m-mac", "m-win"), submitted -> {
            submitted.sent(List.of(slack), List.of("exec-slack"));
            return response;
        });

        // verifications
        assertThat(runCall().detailsFromResult().apply(response))
                .containsEntry("packages", List.of("slack"))
                .containsEntry("executionIds", List.of("exec-slack"));
    }

    @Test
    void submitBundle_nowUpdateWithAutoUpdateOn_storesTheSettingsAndAutoUpdateButNoAction() {
        // setup
        auditRunsTheWork();
        PackageUpdateSettings settings = PackageUpdateSettings.builder()
                .mode(PackageUpdateMode.WAIT).deadlineSeconds(86_400L).countdownSeconds(120).build();
        SoftwareAutoUpdate autoUpdate = SoftwareAutoUpdate.builder().enabled(true).build();
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().build();

        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.UPDATE), List.of("m1"), submitted -> {
            submitted.settingsChosen(settings, autoUpdate);
            return response;
        });

        // verifications
        assertThat(runCall().detailsFromResult().apply(response))
                .containsEntry("updateMode", PackageUpdateMode.WAIT)
                .containsEntry("deadlineSeconds", 86_400L)
                .containsEntry("countdownSeconds", 120)
                .containsEntry("autoUpdate", true)
                .doesNotContainKey("softwareAction");
    }

    @Test
    void submitBundle_nowUpdateWithAutoUpdateOff_storesNoAutoUpdate() {
        // setup
        auditRunsTheWork();
        SoftwareAutoUpdate autoUpdate = SoftwareAutoUpdate.builder().enabled(false).build();
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().build();

        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.UPDATE), List.of("m1"), submitted -> {
            submitted.settingsChosen(null, autoUpdate);
            return response;
        });

        // verifications
        assertThat(runCall().detailsFromResult().apply(response)).extractingByKey("autoUpdate").isNull();
    }

    @Test
    void submitBundle_scheduleRefused_eventKeepsTheAskedNameTimingAndAction() {
        // execution
        apiAudit.submitBundle(nightlySlackSchedule(), List.of("m1"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetNameOf().apply(null)).isEqualTo("Nightly Slack");
        assertThat(call.detailsFromResult().apply(null))
                .containsEntry("softwareAction", SoftwareAction.INSTALL)
                .containsEntry("startAt", NIGHTLY_START)
                .containsEntry("repeat", 86_400L);
    }

    @Test
    void submitBundle_scheduleCreated_eventLeavesTheTimingToTheSchedule() {
        // setup
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().scheduleId("s1").build();

        // execution
        apiAudit.submitBundle(nightlySlackSchedule(), List.of("m1"), _ -> response);

        // verifications
        assertThat(runCall().detailsFromResult().apply(response)).doesNotContainKeys("startAt", "repeat");
    }

    @Test
    void submitBundle_nowOnOneDevice_targetsThatDevice() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m1"), _ -> null);

        // verifications
        assertThat(runCall().targetIdBeforeCall().get()).isEqualTo("m1");
    }

    @Test
    void submitBundle_nowOnSeveralDevices_storedWithoutATargetDevice() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m1", "m2"), _ -> null);

        // verifications
        assertThat(runCall().targetIdBeforeCall().get()).isNull();
    }

    @Test
    void turnOnAutoUpdate_pendingBundleWithDevices_eventNamesTheSoftwareAndKeepsTheSettings() {
        // setup
        auditRunsTheWork();
        PackageUpdateSettings settings = PackageUpdateSettings.builder()
                .mode(PackageUpdateMode.WAIT).deadlineSeconds(3600L).countdownSeconds(120).build();
        SoftwareResponse chrome = SoftwareResponse.builder().id("title-7").name("Chrome").build();

        // execution
        apiAudit.turnOnAutoUpdate(turnOnInput(), turnedOn -> {
            turnedOn.settingsChosen(settings);
            return chrome;
        });

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetNameOf().apply(chrome)).isEqualTo("Chrome");
        assertThat(call.detailsFromResult().apply(chrome))
                .containsEntry("updateMode", PackageUpdateMode.WAIT)
                .containsEntry("deadlineSeconds", 3600L)
                .containsEntry("countdownSeconds", 120);
    }

    @Test
    void turnOnAutoUpdate_refused_eventHasNoSoftwareName() {
        // execution
        apiAudit.turnOnAutoUpdate(turnOnInput(), _ -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isNull();
    }

    @Test
    void adoptSoftware_oneDevice_eventTargetsThatDevice() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1"), _ -> null);

        // verifications
        assertThat(runCall().targetIdBeforeCall().get()).isEqualTo("mac-1");
    }

    @Test
    void adoptSoftware_oneDevice_eventStoredWithoutComparingTheUnchangedDeviceRecord() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1"), _ -> null);

        // verifications
        assertThat(runCall().compare()).isFalse();
    }

    @Test
    void adoptSoftware_orderReachesOneOfTwoDevices_eventTargetsTheReachedDevice() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetIdBeforeCall().get()).isNull();
        assertThat(call.targetIdFromResult().apply(List.of("mac-2"))).isEqualTo("mac-2");
    }

    @Test
    void adoptSoftware_orderReachesOneOfTwoDevices_detailsNameOnlyTheReachedDeviceAndItsExecution() {
        // setup
        auditRunsTheWork();
        List<String> reached = List.of("mac-2");

        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), adoption -> {
            adoption.packageChosen("postman");
            adoption.sent(reached, "exec-1");
            return reached;
        });

        // verifications
        assertThat(runCall().detailsFromResult().apply(reached)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "softwareIds", List.of("42"),
                "packages", List.of("postman"),
                "machineIds", reached,
                "executionIds", List.of("exec-1")));
    }

    @Test
    void adoptSoftware_orderReachesBothDevices_eventHasNoSingleTarget() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetIdBeforeCall().get()).isNull();
        assertThat(call.targetIdFromResult().apply(List.of("mac-1", "mac-2"))).isNull();
    }

    @Test
    void adoptSoftware_wingetPackage_refusedEventKeepsTheProgramItsPackageAndTheAskedDevices() {
        // setup
        auditRunsTheWork();
        BadRequestException refused =
                new BadRequestException("A program is not adopted into WINGET: winget updates it as it is installed");

        // execution
        assertThatThrownBy(() -> apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), adoption -> {
            adoption.packageChosen("Google.Chrome");
            throw refused;
        })).isSameAs(refused);

        // verifications
        assertThat(runCall().detailsFromResult().apply(null)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "softwareIds", List.of("42"),
                "packages", List.of("Google.Chrome"),
                "machineIds", List.of("mac-1", "mac-2")));
    }

    @Test
    void recordSoftwareScheduleDevicesChanged_devicesChanged_recordsTheAddedAndRemovedDevices() {
        // execution
        apiAudit.recordSoftwareScheduleDevicesChanged("schedule-1",
                new ScheduleDeviceChange(List.of("m3"), List.of("m1"), false));

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId,
                        AuditEntry::getDetails)
                .containsExactly(SOFTWARE_SCHEDULE_DEVICES_SET, SUCCESS, "schedule-1",
                        Map.of("added", List.of("m3"), "removed", List.of("m1")));
    }

    @Test
    void recordSoftwareScheduleDevicesChanged_devicesUnchanged_recordsNoDeviceEvent() {
        // execution
        apiAudit.recordSoftwareScheduleDevicesChanged("schedule-1",
                new ScheduleDeviceChange(List.of(), List.of(), false));

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordTicketsArchived_ticketEditedAfterTheRead_recordedAsMongoArchivedIt() {
        // setup
        Ticket asArchived = Ticket.builder().id("t-1").title("Printer offline on floor 2").organizationId("org-2")
                .deviceId("machine-2").statusId("st-resolved").statusKind(TicketStatusKind.RESOLVED).build();
        TicketStatusDefinition archived = TicketStatusDefinition.builder()
                .id("st-archived").kind(TicketStatusKind.ARCHIVED).build();

        // execution
        apiAudit.recordTicketsArchived(List.of(asArchived), archived);

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(TICKET_STATUS_CHANGE, AuditEntry::getAction)
                .returns("t-1", AuditEntry::getTargetId)
                .returns("Printer offline on floor 2", AuditEntry::getTargetName)
                .returns("org-2", AuditEntry::getOrganizationId)
                .returns("machine-2", AuditEntry::getDeviceId)
                .returns(Map.of("statusId", new AuditChange("st-resolved", "st-archived"),
                        "statusKind", new AuditChange("RESOLVED", "ARCHIVED")), AuditEntry::getChanges);
    }

    @Test
    void recordTicketsMovedToStatus_untitledTicket_namesItsEventByTheTicketNumber() {
        // setup
        Ticket untitled = Ticket.builder().id("t-2").ticketNumber(42).statusId("st-hold")
                .statusKind(TicketStatusKind.CUSTOM).build();

        // execution
        apiAudit.recordTicketsMovedToStatus(List.of(untitled), ticketStatus("st-tech", TicketStatusKind.TECH_REQUIRED));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement().returns("42", AuditEntry::getTargetName);
    }

    @Test
    void recordTicketsMovedToStatus_intoAnotherCustomStatus_storesOnlyTheStatusIdChange() {
        // setup
        Ticket printer = Ticket.builder().id("t-1").title("Printer offline").statusId("st-hold")
                .statusKind(TicketStatusKind.CUSTOM).build();

        // execution
        apiAudit.recordTicketsMovedToStatus(List.of(printer), ticketStatus("st-wait", TicketStatusKind.CUSTOM));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(Map.of("statusId", new AuditChange("st-hold", "st-wait")), AuditEntry::getChanges);
    }

    @Test
    void recordTicketsMovedToStatus_intoAnotherKind_storesTheStatusAndKindChange() {
        // setup
        Ticket printer = Ticket.builder().id("t-1").title("Printer offline").organizationId("org-1")
                .deviceId("machine-1").statusId("st-hold").statusKind(TicketStatusKind.CUSTOM).build();

        // execution
        apiAudit.recordTicketsMovedToStatus(List.of(printer), ticketStatus("st-tech", TicketStatusKind.TECH_REQUIRED));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(TICKET_STATUS_CHANGE, AuditEntry::getAction)
                .returns("t-1", AuditEntry::getTargetId)
                .returns("org-1", AuditEntry::getOrganizationId)
                .returns("machine-1", AuditEntry::getDeviceId)
                .returns(Map.of("statusId", new AuditChange("st-hold", "st-tech"),
                        "statusKind", new AuditChange("CUSTOM", "TECH_REQUIRED")), AuditEntry::getChanges);
    }

    @Test
    void updateTicketNote_newContent_storesTheEvent() {
        // setup
        TicketNote note = ticketNote();

        // execution
        apiAudit.updateTicketNote(note, "Customer called, waiting for logs", () -> note);

        // verifications
        assertThat(runCall().storeIf().test(note)).isTrue();
    }

    @Test
    void updateTicketNote_sameContent_storesNoEvent() {
        // setup
        TicketNote note = ticketNote();

        // execution
        apiAudit.updateTicketNote(note, "Call the customer back", () -> note);

        // verifications
        assertThat(runCall().storeIf().test(note)).isFalse();
    }

    @Test
    void deleteTicketNote_note_auditedAsANoteDeleteOnItsTicket() {
        // execution
        apiAudit.deleteTicketNote(ticketNote(), () -> {
        });

        // verifications
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), any());
        assertThat(callCaptor.getValue())
                .extracting(AuditCall::action, AuditCall::targetType, call -> call.targetIdBeforeCall().get(),
                        call -> call.detailsFromResult().apply(null), AuditCall::compare)
                .containsExactly(TICKET_NOTE_DELETE, AuditTargetType.TICKET, "ticket-1",
                        Map.of("noteIds", List.of("note-1")), false);
    }

    @Test
    void recordTicketAssigneeChange_anotherAssignee_recordsTheAssignmentWithTheChange() {
        // setup
        Ticket saved = Ticket.builder().id("t-1").assignedTo("u-new").assignedName("Name u-new").build();

        // execution
        apiAudit.recordTicketAssigneeChange("t-1", "u-new", "u-old", "Name u-old", saved);

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails, AuditEntry::getChanges)
                .containsExactly(TICKET_ASSIGN, "t-1", Map.of("assigneeId", "u-new"),
                        Map.of("assignedTo", new AuditChange("u-old", "u-new"),
                                "assignedName", new AuditChange("Name u-old", "Name u-new")));
    }

    @Test
    void recordTicketAssigneeChange_sameAssignee_recordsNoAssignment() {
        // setup
        Ticket saved = Ticket.builder().id("t-1").assignedTo("u-1").assignedName("Name u-1").build();

        // execution
        apiAudit.recordTicketAssigneeChange("t-1", "u-1", "u-1", "Name u-1", saved);

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void addTicketTag_knownTag_auditedWithTheTagIdAndKey() {
        // execution
        apiAudit.addTicketTag("ticket-1", "tag-1", URGENT_TAG, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(TICKET_TAG_ADD), eq(AuditTargetType.TICKET), eq("ticket-1"),
                eq(URGENT_TAG_DETAILS), any());
    }

    @Test
    void removeTicketTag_knownTag_auditedWithTheTagIdAndKey() {
        // execution
        apiAudit.removeTicketTag("ticket-1", "tag-1", URGENT_TAG, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(TICKET_TAG_REMOVE), eq(AuditTargetType.TICKET),
                eq("ticket-1"), eq(URGENT_TAG_DETAILS), any());
    }

    @Test
    void recordTicketTagAdded_twoTags_recordsOneAddPerTag() {
        // setup
        Tag vip = Tag.builder().id("tag-2").key("vip").build();

        // execution
        apiAudit.recordTicketTagAdded("ticket-1", "tag-1", URGENT_TAG);
        apiAudit.recordTicketTagAdded("ticket-1", "tag-2", vip);

        // verifications
        verify(auditRecorder, times(2)).record(entryCaptor.capture());
        assertThat(entryCaptor.getAllValues())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple(TICKET_TAG_ADD, "ticket-1", URGENT_TAG_DETAILS),
                        tuple(TICKET_TAG_ADD, "ticket-1", Map.of("tagIds", List.of("tag-2"), "tagKeys", List.of("vip"))));
    }

    @Test
    void recordTicketTagRemoved_tagRecordGone_recordsOnlyTheTagId() {
        // execution
        apiAudit.recordTicketTagRemoved("ticket-1", "t1", null);

        // verifications
        verify(auditRecorder).record(entryCaptor.capture());
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(TICKET_TAG_REMOVE, "ticket-1", Map.of("tagIds", List.of("t1")));
    }

    private static TicketNote ticketNote() {
        return TicketNote.builder().id("note-1").ticketId("ticket-1").authorId("user-1")
                .content("Call the customer back").build();
    }

    private static TicketStatusDefinition ticketStatus(String id, TicketStatusKind kind) {
        return TicketStatusDefinition.builder().id(id).kind(kind).build();
    }

    private static SubmitSoftwareBundleInput bundleInput(SoftwareAction action) {
        SoftwarePackageInput slack = new SoftwarePackageInput();
        slack.setPackageManager(PackageManagerType.BREW);
        slack.setPackageName("slack");
        SubmitSoftwareBundleInput input = new SubmitSoftwareBundleInput();
        input.setId("b1");
        input.setAction(action);
        input.setPackages(List.of(slack));
        return input;
    }

    private static SubmitSoftwareBundleInput nightlySlackSchedule() {
        SoftwareBundleScheduleInput schedule = new SoftwareBundleScheduleInput();
        schedule.setName("Nightly Slack");
        schedule.setStartAt(NIGHTLY_START);
        schedule.setRepeat(86_400L);
        SubmitSoftwareBundleInput input = bundleInput(SoftwareAction.INSTALL);
        input.setSchedule(schedule);
        return input;
    }

    private static TurnOnSoftwareAutoUpdateInput turnOnInput() {
        TurnOnSoftwareAutoUpdateInput input = new TurnOnSoftwareAutoUpdateInput();
        input.setSoftwareId("title-7");
        input.setBundleId("b1");
        return input;
    }

    private Supplier<ScriptRun> givenDispatched(ScriptRun run) {
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(run);
        return () -> run;
    }

    private Map<String, Object> storedDetails(ScriptRun run) {
        return runCall().detailsFromResult().apply(run);
    }

    private static ScriptRun scriptRun(List<String> defaultArgs) {
        return new ScriptRun(DISPATCHED, List.of("machine-1"), ScriptResponse.builder()
                .id("script-1")
                .shell(BASH)
                .scriptBody("echo $REGION")
                .defaultArgs(defaultArgs)
                .envVars(List.of(envVar("REGION", "eu", false), envVar("TOKEN", "s3cr3t", true)))
                .build());
    }

    private static RunScriptInput runInput(List<ScriptEnvVarInput> envVars, List<String> args) {
        RunScriptInput input = new RunScriptInput();
        input.setMachineId("machine-1");
        input.setScriptId("script-1");
        input.setPrivilegeLevel(ADMIN);
        input.setEnvVars(envVars);
        input.setArgs(args);
        return input;
    }

    private static BatchRunScriptInput draftRun(List<String> machineIds, String scriptBody, ScriptShell shell) {
        BatchRunScriptInput input = new BatchRunScriptInput();
        input.setMachineIds(machineIds);
        input.setScriptId("script-1");
        input.setPrivilegeLevel(ADMIN);
        input.setScriptBody(scriptBody);
        input.setShell(shell);
        return input;
    }

    private static ScriptEnvVarInput envVar(String name, String value, boolean secret) {
        return ScriptEnvVarInput.builder().name(name).value(value).secret(secret).build();
    }

    private static KnowledgeBaseItem savedArticle(KnowledgeBaseArticleStatus status, String parentId) {
        return KnowledgeBaseItem.builder()
                .id("a1")
                .type(KnowledgeBaseItemType.ARTICLE)
                .parentId(parentId)
                .status(status)
                .build();
    }

    private static KnowledgeBaseItem kbFolder(String id, String name) {
        return KnowledgeBaseItem.builder().id(id).type(KnowledgeBaseItemType.FOLDER).name(name).build();
    }

    private static KnowledgeBaseItem kbArticle(KnowledgeBaseArticleStatus status) {
        return KnowledgeBaseItem.builder()
                .id("article-1")
                .type(KnowledgeBaseItemType.ARTICLE)
                .name("VPN setup")
                .status(status)
                .build();
    }

    private static KnowledgeBaseItemAttachment savedAttachment(String id, String fileName) {
        return KnowledgeBaseItemAttachment.builder().id(id).itemId("article-1").fileName(fileName).build();
    }

    private static Tag removedTag(TagEntityType entityType) {
        return Tag.builder().id("tag-9").key("urgent").entityType(entityType).build();
    }

    private List<AuditEntry> recordedEntries() {
        verify(auditRecorder).recordAll(entriesCaptor.capture());
        return entriesCaptor.getValue();
    }

    private void auditRunsTheWork() {
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(call -> call.<AuditedWork<?, ?>>getArgument(1).run());
    }

    private AuditCall runCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
