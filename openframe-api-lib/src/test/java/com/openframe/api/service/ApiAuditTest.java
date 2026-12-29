package com.openframe.api.service;

import com.google.cloud.storage.StorageException;
import com.openframe.api.dto.knowledgebase.UpdateArticleCommand;
import com.openframe.api.dto.rmm.software.SoftwareBundleResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleScheduleInput;
import com.openframe.api.dto.rmm.software.SoftwarePackageInput;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.dto.rmm.software.SubmitSoftwareBundleInput;
import com.openframe.api.dto.rmm.software.TurnOnSoftwareAutoUpdateInput;
import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.assignment.AssignmentItemType;
import com.openframe.data.document.assignment.AssignmentTargetType;
import com.openframe.data.document.assignment.ItemAssignment;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.knowledgebase.KnowledgeBaseArticleStatus;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItem;
import com.openframe.data.document.knowledgebase.KnowledgeBaseItemType;
import com.openframe.data.document.packagesearch.PackageManagerType;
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
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditEntry.AuditEntryBuilder;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_UPDATE;
import static com.openframe.data.document.audit.AuditAction.KB_ARTICLE_ARCHIVE;
import static com.openframe.data.document.audit.AuditAction.KB_ATTACHMENT_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_MOVE;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.KB_ITEM_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.LINK_DELETE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.TICKET_ASSIGN;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_REMOVE;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.TOOL_PROXY_CALL_RUN;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.rmm.schedule.ScheduleOfflineBehavior.RETRY_ON_RECONNECT;
import static com.openframe.data.document.rmm.schedule.ScheduleTimeReference.DEVICE_LOCAL;
import static com.openframe.data.document.tag.TagEntityType.KNOWLEDGE_ARTICLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiAuditTest {

    private static final Map<String, Object> REMOVED_TAG_DETAILS =
            Map.of("tagIds", List.of("tag-9"), "tagKeys", List.of("urgent"));
    private static final Tag KB_TAG = Tag.builder().id("tag-1").key("env").build();
    private static final Instant NIGHTLY_START = Instant.parse("2026-09-15T02:00:00Z");
    private static final String POLICY_PATH = "/api/v1/fleet/policies/7";
    private static final String POLICY_READ_PATH = "/api/latest/fleet/policies/7";
    private static final IntegratedTool FLEET =
            IntegratedTool.builder().id("tool-1").key("fleetmdm-server").name("Fleet").build();

    @Mock
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private AuditRecorder auditRecorder;
    @Mock
    private TagRepository tagRepository;
    @Mock
    private KnowledgeBaseItemRepository knowledgeBaseItemRepository;
    @Mock
    private IntegratedToolRepository toolRepository;
    @Mock
    private ToolConnectionRepository toolConnectionRepository;
    @Mock
    private MachineRepository machineRepository;
    @Mock
    private Function<String, ResponseEntity<String>> read;
    @Mock
    private Supplier<ResponseEntity<String>> work;
    @Captor
    private ArgumentCaptor<List<AuditEntry>> entriesCaptor;
    @Captor
    private ArgumentCaptor<AuditEntryBuilder> failedEntryCaptor;
    @Captor
    private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks
    private ApiAudit apiAudit;

    @Test
    void assignItem_linkedToACustomer_eventFiledUnderThatCustomer() {
        // execution
        apiAudit.assignItem(articleLinkTo(AssignmentTargetType.ORGANIZATION, "o1", "Dunder Mifflin"), () -> null);

        // verifications
        assertThat(runCall())
                .returns(true, AuditCall::ignoresTargetOrganizationAndDevice)
                .returns("o1", call -> call.organizationIdOf().apply(null))
                .returns(null, call -> call.deviceIdOf().apply(null));
    }

    @Test
    void assignItem_linkedToADevice_eventFiledUnderThatDevice() {
        // execution
        apiAudit.assignItem(articleLinkTo(AssignmentTargetType.DEVICE, "m1", "Reception PC"), () -> null);

        // verifications
        assertThat(runCall())
                .returns(true, AuditCall::ignoresTargetOrganizationAndDevice)
                .returns(null, call -> call.organizationIdOf().apply(null))
                .returns("m1", call -> call.deviceIdOf().apply(null));
    }

    @Test
    void assignItem_linkedToATicket_eventKeepsTheCustomerAndDeviceOfTheItem() {
        // execution
        apiAudit.assignItem(articleLinkTo(AssignmentTargetType.TICKET, "t1", "42"), () -> null);

        // verifications
        assertThat(runCall().ignoresTargetOrganizationAndDevice()).isFalse();
    }

    @Test
    void assignItem_articleLinked_eventTargetsTheArticle() {
        // execution
        apiAudit.assignItem(articleLinkTo(AssignmentTargetType.ORGANIZATION, "o1", "Dunder Mifflin"), () -> null);

        // verifications
        assertThat(runCall().targetType()).isEqualTo(AuditTargetType.KB_ARTICLE);
    }

    @Test
    void unassignItem_articleLinkedToACustomer_deleteEventNamesThatCustomer() {
        // execution
        apiAudit.unassignItem(articleLinkTo(AssignmentTargetType.ORGANIZATION, "o1", "Dunder Mifflin"), () -> {
        });

        // verifications
        verify(auditedMethodRunner).runWithoutResult(callCaptor.capture(), any());
        Map<String, Object> details = Map.of(
                "targetType", AuditTargetType.ORGANIZATION,
                "targetIds", List.of("o1"),
                "targetNames", List.of("Dunder Mifflin"));
        assertThat(callCaptor.getValue())
                .returns(LINK_DELETE, AuditCall::action)
                .returns("a1", call -> call.targetIdBeforeCall().get())
                .returns(details, call -> call.detailsOf().apply(null));
    }

    @Test
    void recordTagRemovals_ticketTag_oneRemovalEventPerTicket() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.TICKET), List.of("ticket-1", "ticket-2"));

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::targetTypeOrDefault,
                        AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple(TICKET_TAG_REMOVE, SUCCESS, AuditTargetType.TICKET, "ticket-1", REMOVED_TAG_DETAILS),
                        tuple(TICKET_TAG_REMOVE, SUCCESS, AuditTargetType.TICKET, "ticket-2", REMOVED_TAG_DETAILS));
    }

    @Test
    void recordTagRemovals_scriptTag_scriptRemovalEvents() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.SCRIPT), List.of("script-1"));

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::targetTypeOrDefault, AuditEntry::getTargetId)
                .containsExactly(tuple(SCRIPT_TAG_REMOVE, AuditTargetType.SCRIPT, "script-1"));
    }

    @Test
    void recordTagRemovals_knowledgeBaseItemGone_removalEventOnlyForTheRemainingItem() {
        // setup
        when(knowledgeBaseItemRepository.findAllById(List.of("folder-1", "folder-gone")))
                .thenReturn(List.of(kbFolder("folder-1", "Guides")));

        // execution
        apiAudit.recordTagRemovals(removedTag(KNOWLEDGE_ARTICLE), List.of("folder-1", "folder-gone"));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId,
                        AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(tuple(KB_ITEM_TAG_REMOVE, AuditTargetType.KB_FOLDER, "folder-1", "Guides",
                        REMOVED_TAG_DETAILS));
    }

    @Test
    void recordTagRemovals_deviceTag_noChildEvents() {
        // execution
        apiAudit.recordTagRemovals(removedTag(TagEntityType.DEVICE), List.of("m-1"));

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @ParameterizedTest
    @CsvSource({"FOLDER, KB_FOLDER_RENAME", "ARTICLE, KB_ARTICLE_UPDATE"})
    void renameKbItem_itemType_renamedUnderTheActionOfItsType(KnowledgeBaseItemType type, AuditAction action) {
        // setup
        KnowledgeBaseItem item = KnowledgeBaseItem.builder().id("item-1").type(type).build();

        // execution
        apiAudit.renameKbItem(item, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(action), eq("item-1"), any(Supplier.class));
    }

    @Test
    void changeKbArticleStatus_archivedArticle_runsUnderUnarchive() {
        // setup
        KnowledgeBaseItem archived = kbArticle(KnowledgeBaseArticleStatus.ARCHIVED);

        // execution
        apiAudit.changeKbArticleStatus(archived, KnowledgeBaseArticleStatus.PUBLISHED, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(AuditAction.KB_ARTICLE_UNARCHIVE), eq("article-1"), any(Supplier.class));
    }

    @Test
    void archiveKbArticles_publishedArticle_recordsItsArchiveWithTheParentChange() {
        // setup
        KnowledgeBaseItem article = savedArticle(KnowledgeBaseArticleStatus.PUBLISHED, "folder-3");

        // execution
        apiAudit.archiveKbArticles(List.of(article), () -> {
            article.setStatus(KnowledgeBaseArticleStatus.ARCHIVED);
            article.setParentId(null);
        });

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetName,
                        AuditEntry::getChanges)
                .containsExactly(tuple(KB_ARTICLE_ARCHIVE, "a1", "VPN setup", Map.of(
                        "status", new AuditChange(KnowledgeBaseArticleStatus.PUBLISHED, KnowledgeBaseArticleStatus.ARCHIVED),
                        "parentId", new AuditChange("folder-3", null))));
    }

    @Test
    void archiveKbArticles_alreadyArchivedArticle_recordsOnlyItsMove() {
        // execution
        apiAudit.archiveKbArticles(List.of(savedArticle(KnowledgeBaseArticleStatus.ARCHIVED, "folder-1")), () -> {
        });

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetType,
                        AuditEntry::getChanges)
                .containsExactly(tuple(KB_ITEM_MOVE, "a1", AuditTargetType.KB_ARTICLE,
                        Map.of("parentId", new AuditChange("folder-1", null))));
    }

    @Test
    void recordKbChildrenMoved_articleAndSubFolder_recordsAMoveOfEachChildWithItsType() {
        // setup
        KnowledgeBaseItem article = savedArticle(KnowledgeBaseArticleStatus.DRAFT, "folder-2");
        KnowledgeBaseItem subFolder = kbFolder("folder-3", "Guides");
        subFolder.setParentId("folder-2");

        // execution
        apiAudit.recordKbChildrenMoved(List.of(article, subFolder), "folder-1");

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetType,
                        AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly(
                        tuple(KB_ITEM_MOVE, "a1", AuditTargetType.KB_ARTICLE, "VPN setup",
                                Map.of("parentId", new AuditChange("folder-1", "folder-2"))),
                        tuple(KB_ITEM_MOVE, "folder-3", AuditTargetType.KB_FOLDER, "Guides",
                                Map.of("parentId", new AuditChange("folder-1", "folder-2"))));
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
        assertThat(runCall().detailsOf().apply(null))
                .containsEntry("name", "New title")
                .containsEntry("summary", "New summary")
                .containsEntry("parentId", "f2")
                .containsEntry("moveToRoot", true)
                .containsEntry("organizationIds", List.of("o1"))
                .containsEntry("attachmentTempIds", List.of("tmp1"))
                .containsEntry("sentEmpty", List.of());
    }

    @Test
    void updateKbArticle_refusedWithEmptyLists_detailsNameTheTagsAndLinksToRemove() {
        // setup
        UpdateArticleCommand command = UpdateArticleCommand.builder()
                .id("a1")
                .tagIds(List.of())
                .assignedOrganizationIds(List.of())
                .assignedDeviceIds(List.of())
                .assignedTicketIds(List.of())
                .assignedKnowledgeArticleIds(List.of())
                .attachmentTempIds(List.of())
                .deleteAttachmentIds(List.of())
                .build();

        // execution
        apiAudit.updateKbArticle(command, KnowledgeBaseItemType.ARTICLE, () -> null);

        // verifications
        assertThat(runCall().detailsOf().apply(null)).containsEntry("sentEmpty",
                List.of("articleIds", "deviceIds", "organizationIds", "tagIds", "ticketIds"));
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
        assertThat(runCall().detailsOf().apply(kbArticle(KnowledgeBaseArticleStatus.DRAFT))).isEmpty();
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
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getTargetName,
                        AuditEntry::getChanges)
                .containsExactly(tuple(action, "a1", "VPN setup", Map.of("status", new AuditChange(before, after))));
    }

    @Test
    void recordKbStatusAndMove_movedToAnotherFolder_recordsTheMoveOfTheArticle() {
        // setup
        KnowledgeBaseItem saved = savedArticle(KnowledgeBaseArticleStatus.DRAFT, "f2");

        // execution
        apiAudit.recordKbStatusAndMove(saved, KnowledgeBaseArticleStatus.DRAFT, "f1");

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetName,
                        AuditEntry::getChanges)
                .containsExactly(tuple(KB_ITEM_MOVE, AuditTargetType.KB_ARTICLE, "VPN setup",
                        Map.of("parentId", new AuditChange("f1", "f2"))));
    }

    @Test
    void recordKbStatusAndMove_sameStatusAndFolder_recordsNoStatusOrMove() {
        // setup
        KnowledgeBaseItem saved = savedArticle(KnowledgeBaseArticleStatus.PUBLISHED, "f1");

        // execution
        apiAudit.recordKbStatusAndMove(saved, KnowledgeBaseArticleStatus.PUBLISHED, "f1");

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(List.of());
    }

    @Test
    void moveKbItem_toTheRoot_auditedWithNoParent() {
        // execution
        apiAudit.moveKbItem(kbFolder("item-1", "Docs"), null, () -> null);

        // verifications
        verify(auditedMethodRunner).run(eq(KB_ITEM_MOVE), eq(AuditTargetType.KB_FOLDER), eq("item-1"),
                eq(Collections.singletonMap("parentId", null)), any(Supplier.class));
    }

    @Test
    void addKbItemTag_unknownTag_refusalAuditedWithTheTagIdOnly() {
        // setup
        KnowledgeBaseItem article = KnowledgeBaseItem.builder().id("article-1").type(KnowledgeBaseItemType.ARTICLE).build();
        Map<String, Object> details = new HashMap<>();
        details.put("tagIds", List.of("tag-unknown"));
        details.put("tagKeys", null);

        // execution
        apiAudit.addKbItemTag("article-1", article, "tag-unknown", null, () -> true);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(eq(KB_ITEM_TAG_ADD), eq(AuditTargetType.KB_ARTICLE), eq("article-1"),
                eq(details), any());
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
    void recordScriptTagChanges_tagsChanged_recordsAnAddPerNewTagAndARemovePerDroppedTag() {
        // setup
        when(tagRepository.findAllById(List.of("t3", "t1"))).thenReturn(
                List.of(Tag.builder().id("t3").key("region").build(), Tag.builder().id("t1").key("env").build()));

        // execution
        apiAudit.recordScriptTagChanges("script-1", Set.of("t1", "t2"), Set.of("t2", "t3"));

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
        apiAudit.recordScriptTagChanges("script-1", Set.of("t1", "t2"), Set.of("t1", "t2"));

        // verifications
        verifyNoInteractions(tagRepository, auditRecorder);
    }

    @Test
    void recordScriptTagChanges_tagRecordNotFound_recordsTheEventWithoutTagKeys() {
        // execution
        apiAudit.recordScriptTagChanges("script-1", Set.of(), Set.of("t1"));

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::plainDetails)
                .containsExactly(tuple(SCRIPT_TAG_ADD, Map.of("tagIds", List.of("t1"))));
    }

    @ParameterizedTest
    @CsvSource({"INSTALL, SOFTWARE_INSTALL", "UPDATE, SOFTWARE_UPDATE"})
    void submitBundle_now_auditedUnderTheActionOfTheBundle(SoftwareAction softwareAction, AuditAction expected) {
        // execution
        apiAudit.submitBundle(bundleInput(softwareAction), List.of("m1"), _ -> null);

        // verifications
        assertThat(runCall().action()).isEqualTo(expected);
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
                .returns("s1", call -> call.targetIdOf().apply(response));
    }

    @Test
    void submitBundle_refused_keepsTheAskedPackages() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m-win"), _ -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("slack");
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
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("title-7");
    }

    @Test
    void submitBundle_refusedAfterThePackagesWereChosen_namesTheProgramNotTheAskedSoftware() {
        // setup
        auditRunsTheWork();
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");
        SubmitSoftwareBundleInput input = bundleInput(SoftwareAction.UPDATE);
        input.setPackages(List.of(bySoftware));
        SoftwareBundlePackage chrome = SoftwareBundlePackage.builder()
                .packageManager(PackageManagerType.WINGET).packageName("Google.Chrome").build();

        // execution
        apiAudit.submitBundle(input, List.of("m1"), submitted -> {
            submitted.packagesChosen(List.of(chrome));
            return null;
        });

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isEqualTo("Google.Chrome");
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
        AuditCall call = runCall();
        assertThat(call.targetNameOf().apply(response)).isEqualTo("slack");
        assertThat(call.detailsOf().apply(response)).isEqualTo(Map.of("bundleIds", List.of("b1"),
                "machineIds", List.of("m-mac", "m-win"), "executionIds", List.of("exec-slack")));
    }

    @Test
    void submitBundle_nowUpdateWithAutoUpdateOn_storesAutoUpdate() {
        // setup
        auditRunsTheWork();
        SoftwareAutoUpdate autoUpdate = SoftwareAutoUpdate.builder().enabled(true).build();
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().build();

        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.UPDATE), List.of("m1"), submitted -> {
            submitted.settingsChosen(null, autoUpdate);
            return response;
        });

        // verifications
        assertThat(runCall().detailsOf().apply(response)).containsEntry("autoUpdate", true);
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
        assertThat(runCall().detailsOf().apply(response)).extractingByKey("autoUpdate").isNull();
    }

    @Test
    void submitBundle_scheduleRefused_keepsTheAskedTimingAndAction() {
        // execution
        apiAudit.submitBundle(nightlySlackSchedule(), List.of("m1"), _ -> null);

        // verifications
        assertThat(runCall().detailsOf().apply(null))
                .containsEntry("softwareAction", SoftwareAction.INSTALL)
                .containsEntry("packages", List.of("slack"))
                .containsEntry("startAt", NIGHTLY_START)
                .containsEntry("repeat", 86_400L)
                .containsEntry("offlineBehavior", RETRY_ON_RECONNECT)
                .containsEntry("reconnectWindowSeconds", 7_200L)
                .containsEntry("timeReference", DEVICE_LOCAL);
    }

    @Test
    void submitBundle_scheduleCreated_eventLeavesTheTimingToTheSchedule() {
        // setup
        SoftwareBundleResponse response = SoftwareBundleResponse.builder().scheduleId("s1").build();

        // execution
        apiAudit.submitBundle(nightlySlackSchedule(), List.of("m1"), _ -> response);

        // verifications
        assertThat(runCall().detailsOf().apply(response)).doesNotContainKeys(
                "startAt", "repeat", "offlineBehavior", "reconnectWindowSeconds", "timeReference");
    }

    @Test
    void submitBundle_nowOnOneDevice_storesThatDeviceWithoutADeviceList() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m1"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.deviceIdOf().apply(null)).isEqualTo("m1");
        assertThat(call.detailsOf().apply(null)).doesNotContainKey("machineIds");
    }

    @Test
    void submitBundle_nowOnSeveralDevices_storedWithoutOneDeviceAndWithTheDeviceList() {
        // execution
        apiAudit.submitBundle(bundleInput(SoftwareAction.INSTALL), List.of("m1", "m2"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.deviceIdOf().apply(null)).isNull();
        assertThat(call.detailsOf().apply(null)).containsEntry("machineIds", List.of("m1", "m2"));
    }

    @Test
    void turnOnAutoUpdate_turnedOn_eventNamesTheSoftware() {
        // setup
        SoftwareResponse chrome = SoftwareResponse.builder().id("title-7").name("Chrome").build();

        // execution
        apiAudit.turnOnAutoUpdate(turnOnInput(), _ -> chrome);

        // verifications
        assertThat(runCall().targetNameOf().apply(chrome)).isEqualTo("Chrome");
    }

    @Test
    void turnOnAutoUpdate_refused_eventHasNoSoftwareName() {
        // execution
        apiAudit.turnOnAutoUpdate(turnOnInput(), _ -> null);

        // verifications
        assertThat(runCall().targetNameOf().apply(null)).isNull();
    }

    @Test
    void adoptSoftware_orderReachesOneOfTwoDevices_eventHasOnlyTheReachedDevice() {
        // setup
        auditRunsTheWork();
        List<String> reached = List.of("mac-2");

        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), adoption -> {
            adoption.sent(reached, "exec-1");
            return reached;
        });

        // verifications
        AuditCall call = runCall();
        assertThat(call.deviceIdOf().apply(reached)).isEqualTo("mac-2");
        assertThat(call.detailsOf().apply(reached))
                .containsEntry("machineIds", null)
                .containsEntry("executionIds", List.of("exec-1"));
    }

    @Test
    void adoptSoftware_refusedOnTwoDevices_eventListsBothAskedDevices() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1", "mac-2"), _ -> null);

        // verifications
        AuditCall call = runCall();
        assertThat(call.deviceIdOf().apply(null)).isNull();
        assertThat(call.detailsOf().apply(null)).containsEntry("machineIds", List.of("mac-1", "mac-2"));
    }

    @Test
    void adoptSoftware_packageChosen_eventTargetsTheSoftwareByItsPackageName() {
        // setup
        auditRunsTheWork();

        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1"), adoption -> {
            adoption.packageChosen("postman");
            return List.of("mac-1");
        });

        // verifications
        AuditCall call = runCall();
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("42");
        assertThat(call.targetNameOf().apply(null)).isEqualTo("postman");
    }

    @Test
    void adoptSoftware_refused_eventHasTheAskedDevice() {
        // execution
        apiAudit.adoptSoftware("42", List.of("mac-1"), _ -> null);

        // verifications
        assertThat(runCall().deviceIdOf().apply(null)).isEqualTo("mac-1");
    }

    @Test
    void recordTicketsMovedToStatus_intoAnotherCustomStatus_storesBothNamesAndOnlyTheStatusIdChange() {
        // setup
        Ticket printer = Ticket.builder().id("t-1").title("Printer offline").statusId("st-hold")
                .statusKind(TicketStatusKind.CUSTOM).build();

        // execution
        apiAudit.recordTicketsMovedToStatus(List.of(printer), ticketStatus("st-hold", TicketStatusKind.CUSTOM),
                ticketStatus("st-wait", TicketStatusKind.CUSTOM));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(Map.of("fromStatus", "name of st-hold", "toStatus", "name of st-wait"), AuditEntry::getDetails)
                .returns(Map.of("statusId", new AuditChange("st-hold", "st-wait")), AuditEntry::getChanges);
    }

    @Test
    void transitionTicket_statusesFound_storesTheirNames() {
        // setup
        TransitionTicketInput input = TransitionTicketInput.builder().ticketId("t-1").toStatusId("st-wait").build();
        TicketStatusDefinition onHold = ticketStatus("st-hold", TicketStatusKind.CUSTOM);
        TicketStatusDefinition waiting = ticketStatus("st-wait", TicketStatusKind.CUSTOM);
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(call -> call.<AuditedWork<Ticket, RuntimeException>>getArgument(1).run());

        // execution
        apiAudit.transitionTicket(input, transition -> {
            transition.statusesFound(onHold, waiting);
            return new Ticket();
        });

        // verifications
        assertThat(runCall().detailsOf().apply(null))
                .containsEntry("fromStatus", "name of st-hold")
                .containsEntry("toStatus", "name of st-wait");
    }

    @Test
    void recordTicketsMovedToStatus_intoAnotherKind_storesTheStatusAndKindChange() {
        // setup
        Ticket printer = Ticket.builder().id("t-1").title("Printer offline").statusId("st-hold")
                .statusKind(TicketStatusKind.CUSTOM).build();

        // execution
        apiAudit.recordTicketsMovedToStatus(List.of(printer), ticketStatus("st-hold", TicketStatusKind.CUSTOM),
                ticketStatus("st-tech", TicketStatusKind.TECH_REQUIRED));

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(Map.of("statusId", new AuditChange("st-hold", "st-tech"),
                        "statusKind", new AuditChange(TicketStatusKind.CUSTOM, TicketStatusKind.TECH_REQUIRED)),
                        AuditEntry::getChanges);
    }

    @Test
    void updateTicketNote_changed_storesTheEvent() {
        // setup
        TicketNote note = ticketNote();

        // execution
        apiAudit.updateTicketNote(note, false, () -> note);

        // verifications
        assertThat(runCall().storeIf().test(note)).isTrue();
    }

    @Test
    void updateTicketNote_unchanged_storesNoEvent() {
        // setup
        TicketNote note = ticketNote();

        // execution
        apiAudit.updateTicketNote(note, true, () -> note);

        // verifications
        assertThat(runCall().storeIf().test(note)).isFalse();
    }

    @Test
    void recordTicketAssigneeChange_anotherAssignee_recordsTheAssignmentWithTheChange() {
        // setup
        Ticket saved = Ticket.builder().id("t-1").title("Printer offline").organizationId("org-1").deviceId("machine-1")
                .assignedTo("u-new").assignedName("Name u-new").build();

        // execution
        apiAudit.recordTicketAssigneeChange(saved, "u-old", "Name u-old");

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        Map<String, AuditChange> changes = Map.of(
                "assignedTo", new AuditChange("u-old", "u-new"),
                "assignedName", new AuditChange("Name u-old", "Name u-new"));
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(TICKET_ASSIGN, AuditEntry::getAction)
                .returns("t-1", AuditEntry::getTargetId)
                .returns("Printer offline", AuditEntry::getTargetName)
                .returns("org-1", AuditEntry::getOrganizationId)
                .returns("machine-1", AuditEntry::getDeviceId)
                .returns(Map.of("assigneeId", "u-new"), AuditEntry::getDetails)
                .returns(changes, AuditEntry::getChanges);
    }

    @Test
    void recordTicketAssigneeChange_sameAssignee_recordsNoAssignment() {
        // setup
        Ticket saved = Ticket.builder().id("t-1").assignedTo("u-1").assignedName("Name u-1").build();

        // execution
        apiAudit.recordTicketAssigneeChange(saved, "u-1", "Name u-1");

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordTicketTagChanges_oneAddedAndOneRemoved_recordsBothInOneBatch() {
        // setup
        when(tagRepository.findAllById(List.of("t3", "t1"))).thenReturn(
                List.of(Tag.builder().id("t3").key("vip").build(), Tag.builder().id("t1").key("urgent").build()));

        // execution
        apiAudit.recordTicketTagChanges("t-1", List.of("t3"), List.of("t1"));

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple(TICKET_TAG_ADD, "t-1", Map.of("tagIds", List.of("t3"), "tagKeys", List.of("vip"))),
                        tuple(TICKET_TAG_REMOVE, "t-1", Map.of("tagIds", List.of("t1"), "tagKeys", List.of("urgent"))));
    }

    @Test
    void admitToolCall_endpointNotAllowed_recordsTheRefusalAndStillRefuses() {
        // setup
        IllegalStateException refusal = new IllegalStateException("Endpoint not permitted");
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(toolRepository.findByKey("fleetmdm-server")).thenReturn(Optional.of(FLEET));

        // execution
        assertThatThrownBy(() -> refuseToolCall(refusal)).isSameAs(refusal);

        // verifications
        verify(auditRecorder).recordOnce(failedEntryCaptor.capture(), eq(refusal),
                eq("fleetmdm-server DELETE /api/v1/fleet/hosts/42"));
        Map<String, Object> details = Map.of(
                "method", "DELETE",
                "path", "/api/v1/fleet/hosts/42");
        assertThat(failedEntryCaptor.getValue().build())
                .returns(TOOL_ENDPOINT_REFUSE, AuditEntry::getAction)
                .returns("tool-1", AuditEntry::getTargetId)
                .returns("Fleet", AuditEntry::getTargetName)
                .returns(details, AuditEntry::getDetails);
    }

    @Test
    void admitToolCall_toolNotConnected_namesTheToolTheCallerAskedFor() {
        // setup
        IllegalStateException refusal = new IllegalStateException("Endpoint not permitted");
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(toolRepository.findByKey("fleetmdm-server")).thenReturn(Optional.empty());

        // execution
        assertThatThrownBy(() -> refuseToolCall(refusal)).isSameAs(refusal);

        // verifications
        verify(auditRecorder).recordOnce(failedEntryCaptor.capture(), eq(refusal),
                eq("fleetmdm-server DELETE /api/v1/fleet/hosts/42"));
        assertThat(failedEntryCaptor.getValue().build()).returns("fleetmdm-server", AuditEntry::getTargetName);
    }

    @Test
    void runToolProxyCall_fleetRefusesACallWithoutAnActionOfItsOwn_isRecordedWithoutTheTextOfFleet() {
        // setup
        String body = "{\"errors\":[{\"name\":\"base\",\"reason\":\"No such script\"}]}";
        ResponseEntity<String> refused = ResponseEntity.status(422).body(body);
        when(work.get()).thenReturn(refused);

        // execution
        ResponseEntity<String> answer = runScript();

        // verifications
        assertThat(answer).isSameAs(refused);
        Map<String, Object> details = Map.of(
                "method", "POST",
                "path", "/api/v1/fleet/scripts/run");
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(TOOL_PROXY_CALL_RUN, AuditEntry::getAction)
                .returns("tool-1", AuditEntry::getTargetId)
                .returns(details, AuditEntry::getDetails)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns(null, AuditEntry::getReason);
    }

    @Test
    void runToolProxyCall_callWithoutAnActionOfItsOwnThrows_isRecordedAsAFailureAndStillThrows() {
        // setup
        IllegalStateException failure = new IllegalStateException("Connection reset");
        when(work.get()).thenThrow(failure);

        // execution
        assertThatThrownBy(this::runScript).isSameAs(failure);

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue()).singleElement()
                .returns(FAILURE, AuditEntry::getOutcome)
                .returns("Something went wrong", AuditEntry::getReason);
    }

    @Test
    void runToolProxyCall_policyUpdated_comparesItWithThePolicyReadBeforeTheCall() {
        // setup
        when(read.apply(POLICY_READ_PATH)).thenReturn(policyNamed("Firewall"));

        // execution
        renamePolicy();

        // verifications
        Map<String, AuditChange> changes = Map.of("name", new AuditChange("Firewall", "Firewall on"));
        assertThat(recordedEntries()).extracting(AuditEntry::getAction, AuditEntry::getChanges)
                .containsExactly(tuple(FLEET_POLICY_UPDATE, changes));
        InOrder inOrder = inOrder(read, work);
        inOrder.verify(read).apply(POLICY_READ_PATH);
        inOrder.verify(work).get();
    }

    @Test
    void runToolProxyCall_readingThePolicyBeforeThrows_stillMakesTheCallAndRecordsIt() {
        // setup
        when(read.apply(POLICY_READ_PATH)).thenThrow(new IllegalStateException("Connection reset"));

        // execution
        ResponseEntity<String> answer = renamePolicy();

        // verifications
        assertThat(answer).isEqualTo(policyNamed("Firewall on"));
        assertThat(recordedEntries()).extracting(AuditEntry::getOutcome, AuditEntry::getChanges)
                .containsExactly(tuple(SUCCESS, null));
    }

    @Test
    void runToolProxyCall_auditOff_onlyMakesTheCall() {
        // setup
        ResponseEntity<String> updated = policyNamed("Firewall on");
        when(auditedMethodRunner.isEnabled()).thenReturn(false);
        when(work.get()).thenReturn(updated);

        // execution
        ResponseEntity<String> answer = apiAudit.runToolProxyCall(FLEET, "PATCH", POLICY_PATH, "{}", read, work);

        // verifications
        assertThat(answer).isSameAs(updated);
        verifyNoInteractions(read, auditRecorder);
    }

    @Test
    void runToolProxyCall_policySetOnTwoDevices_namesThem() {
        // setup
        when(read.apply(POLICY_READ_PATH)).thenReturn(policyNamed("Firewall"));
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(work.get()).thenReturn(ResponseEntity.ok("{}"));
        when(toolConnectionRepository.findByAgentToolIdInAndToolTypeOrderByConnectedAtDesc(List.of("1", "2"),
                ToolType.FLEET_MDM))
                .thenReturn(List.of(fleetConnection("1", "machine-1"), fleetConnection("2", "machine-2")));
        when(machineRepository.findByMachineIdIn(
                argThat(machineIds -> Set.copyOf(machineIds).equals(Set.of("machine-1", "machine-2")))))
                .thenReturn(List.of(device("machine-1", "LAPTOP-7F3A"), device("machine-2", "SRV-DB")));

        // execution
        apiAudit.runToolProxyCall(FLEET, "PUT", POLICY_PATH + "/hosts", "{\"host_ids\":[1,2]}", read, work);

        // verifications
        assertThat(recordedEntries()).singleElement().extracting(AuditEntry::getDetails, MAP)
                .containsEntry("addedNames", List.of("LAPTOP-7F3A", "SRV-DB"));
    }

    private static ItemAssignment articleLinkTo(AssignmentTargetType targetType, String targetId, String targetName) {
        return ItemAssignment.builder()
                .itemId("a1")
                .itemType(AssignmentItemType.KNOWLEDGE_ARTICLE)
                .targetType(targetType)
                .targetId(targetId)
                .displayName(targetName)
                .build();
    }

    private void refuseToolCall(RuntimeException refusal) {
        apiAudit.admitToolCall("fleetmdm-server", "DELETE", "/api/v1/fleet/hosts/42", () -> {
            throw refusal;
        });
    }

    private ResponseEntity<String> runScript() {
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        return apiAudit.runToolProxyCall(FLEET, "POST", "/api/v1/fleet/scripts/run", "{}", read, work);
    }

    private ResponseEntity<String> renamePolicy() {
        when(auditedMethodRunner.isEnabled()).thenReturn(true);
        when(work.get()).thenReturn(policyNamed("Firewall on"));
        return apiAudit.runToolProxyCall(FLEET, "PATCH", POLICY_PATH, "{\"name\":\"Firewall on\"}", read, work);
    }

    private static ResponseEntity<String> policyNamed(String name) {
        return ResponseEntity.ok("{\"policy\":{\"name\":\"" + name + "\"}}");
    }

    private static ToolConnection fleetConnection(String hostId, String machineId) {
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId(hostId);
        connection.setMachineId(machineId);
        return connection;
    }

    private static Machine device(String machineId, String hostname) {
        Machine device = new Machine();
        device.setMachineId(machineId);
        device.setHostname(hostname);
        return device;
    }

    private static TicketNote ticketNote() {
        return TicketNote.builder().id("note-1").ticketId("ticket-1").authorId("user-1")
                .content("Call the customer back").build();
    }

    private static TicketStatusDefinition ticketStatus(String id, TicketStatusKind kind) {
        return TicketStatusDefinition.builder().id(id).name("name of " + id).kind(kind).build();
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
        schedule.setOfflineBehavior(RETRY_ON_RECONNECT);
        schedule.setReconnectWindowSeconds(7_200L);
        schedule.setTimeReference(DEVICE_LOCAL);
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

    private static KnowledgeBaseItem savedArticle(KnowledgeBaseArticleStatus status, String parentId) {
        return KnowledgeBaseItem.builder()
                .id("a1")
                .type(KnowledgeBaseItemType.ARTICLE)
                .name("VPN setup")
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
