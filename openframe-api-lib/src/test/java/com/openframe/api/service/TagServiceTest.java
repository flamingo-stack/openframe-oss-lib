package com.openframe.api.service;

import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import com.openframe.api.dto.device.DeviceFilterOption;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditExpressions;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.api.dto.device.MachineTag;
import com.openframe.api.service.TagService.DeletedTag;
import com.openframe.audit.AuditCall;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.openframe.api.service.ScopedTestCallers.signInScopedTo;
import static com.openframe.data.document.audit.AuditAction.TAG_DELETE;
import static com.openframe.data.document.tag.TagEntityType.DEVICE;
import static com.openframe.data.document.tag.TagEntityType.KNOWLEDGE_ARTICLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TagServiceTest {

    @Mock private TagRepository tagRepository;
    @Mock private TagAssignmentRepository tagAssignmentRepository;
    @Mock private ApiAudit apiAudit;
    @Mock private KnowledgeBaseItemRepository knowledgeBaseItemRepository;
    @Mock private MachineRepository machineRepository;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    private TagService tagService;

    private final Tag newTag = Tag.builder()
            .id("tag-1")
            .key("NewTag")
            .entityType(KNOWLEDGE_ARTICLE)
            .build();

    @BeforeEach
    void setUp() {
        tagService = new TagService(tagRepository, tagAssignmentRepository, apiAudit, knowledgeBaseItemRepository,
                machineRepository);
    }

    @Test
    void createTagReturnsExactMatchWithoutSaving() {
        when(tagRepository.findByKeyAndEntityType("NewTag", KNOWLEDGE_ARTICLE)).thenReturn(newTag);

        Tag result = tagService.createTag("NewTag", KNOWLEDGE_ARTICLE, null, null);

        assertThat(result).isSameAs(newTag);
        verify(tagRepository, never()).save(any());
        verifyNoInteractions(apiAudit);
    }

    @Test
    void createTagRejectsCaseVariantDuplicate() {
        when(tagRepository.findByKeyAndEntityType("NEWTAG", KNOWLEDGE_ARTICLE)).thenReturn(null);
        when(tagRepository.existsByKeyIgnoreCaseAndEntityType("NEWTAG", KNOWLEDGE_ARTICLE)).thenReturn(true);
        auditRunsTheCreate();

        assertThatThrownBy(() -> tagService.createTag("NEWTAG", KNOWLEDGE_ARTICLE, null, null))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("NEWTAG");
        verify(tagRepository, never()).save(any());
    }

    @Test
    void createTagSavesWhenNoCaseVariantExists() {
        when(tagRepository.findByKeyAndEntityType("Printers", KNOWLEDGE_ARTICLE)).thenReturn(null);
        when(tagRepository.existsByKeyIgnoreCaseAndEntityType("Printers", KNOWLEDGE_ARTICLE)).thenReturn(false);
        when(tagRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        auditRunsTheCreate();

        Tag result = tagService.createTag("Printers", KNOWLEDGE_ARTICLE, "desc", "#FF8800");

        assertThat(result.getKey()).isEqualTo("Printers");
        assertThat(result.getEntityType()).isEqualTo(KNOWLEDGE_ARTICLE);
        verify(tagRepository).save(any());
    }

    @Test
    void createTagPrefersExactMatchOverCaseVariants() {
        Tag legacyDup = Tag.builder().id("tag-2").key("NEWTAG").entityType(KNOWLEDGE_ARTICLE).build();
        when(tagRepository.findByKeyAndEntityType("NEWTAG", KNOWLEDGE_ARTICLE)).thenReturn(legacyDup);

        Tag result = tagService.createTag("NEWTAG", KNOWLEDGE_ARTICLE, null, null);

        assertThat(result).isSameAs(legacyDup);
        verify(tagRepository, never()).existsByKeyIgnoreCaseAndEntityType(any(), any());
        verify(tagRepository, never()).save(any());
    }

    @Test
    void updateTagRejectsRenameCollidingWithCaseVariantOfAnotherTag() {
        Tag other = Tag.builder().id("tag-2").key("Printers").entityType(KNOWLEDGE_ARTICLE).build();
        when(tagRepository.findById("tag-2")).thenReturn(Optional.of(other));
        when(tagRepository.existsByKeyIgnoreCaseAndEntityTypeAndIdNot("NEWTAG", KNOWLEDGE_ARTICLE, "tag-2"))
                .thenReturn(true);

        assertThatThrownBy(() -> tagService.updateTag("tag-2", "NEWTAG", null, null))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("NEWTAG");
        verify(tagRepository, never()).save(any());
    }

    @Test
    void updateTagAllowsChangingCaseOfOwnKey() {
        when(tagRepository.findById("tag-1")).thenReturn(Optional.of(newTag));
        when(tagRepository.existsByKeyIgnoreCaseAndEntityTypeAndIdNot("NEWTAG", KNOWLEDGE_ARTICLE, "tag-1"))
                .thenReturn(false);
        when(tagRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Tag result = tagService.updateTag("tag-1", "NEWTAG", null, null);

        assertThat(result.getKey()).isEqualTo("NEWTAG");
        verify(tagRepository).save(newTag);
    }

    @Test
    void updateTag_keyTakenByAnotherTag_refusalKeepsTheAskedValues() {
        // execution
        AuditCall updateCall = auditCallOf(audited -> audited.updateTag("tag-1", "Printers", "Office printers",
                "#FF8800"));

        // verifications
        assertThat(updateCall.detailsOf().apply(null)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "key", "Printers", "description", "Office printers", "color", "#FF8800"));
    }

    @Test
    void updateTag_saved_detailsHoldOnlyTheEntityType() {
        // execution
        AuditCall updateCall = auditCallOf(audited -> audited.updateTag("tag-1", null, "Office printers", "#FF8800"));

        // verifications
        assertThat(updateCall.detailsOf().apply(newTag))
                .containsEntry("entityType", KNOWLEDGE_ARTICLE)
                .doesNotContainKeys("key", "description", "color");
    }

    @Test
    void deleteTag_ticketHeldTheTagTwice_countsEachTicketOnce() {
        givenTagOn(TagEntityType.TICKET, "ticket-1", "ticket-1", "ticket-2");

        DeletedTag deleted = tagService.deleteTag("tag-9");

        assertThat(deleted).isEqualTo(new DeletedTag(TagEntityType.TICKET, 2));
    }

    @Test
    void deleteTag_deleted_storesTheEntityTypeAndTheRemovedCount() {
        assertThat(deleteCall().detailsOf().apply(new DeletedTag(TagEntityType.TICKET, 2)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "entityType", TagEntityType.TICKET, "removedAssignments", 2));
    }

    @Test
    void deleteTag_refused_storesNoDetails() {
        AuditCall deleteCall = deleteCall();

        assertThat(deleteCall.action()).isEqualTo(TAG_DELETE);
        assertThat(deleteCall.targetIdBeforeCall().get()).isEqualTo("tag-9");
        assertThat(deleteCall.detailsOf().apply(null)).isEmpty();
    }

    private AuditCall deleteCall() {
        return auditCallOf(audited -> audited.deleteTag("tag-9"));
    }

    private AuditCall auditCallOf(Consumer<TagService> call) {
        AuditedMethodRunner annotationRunner = mock(AuditedMethodRunner.class);
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(tagService);
        proxyFactory.addAspect(new AuditAspect(annotationRunner, new AuditExpressions(new RelayIdCodec())));
        TagService audited = proxyFactory.getProxy();
        call.accept(audited);
        verify(annotationRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private void givenTagOn(TagEntityType entityType, String... entityIds) {
        Tag tag = Tag.builder().id("tag-9").key("urgent").entityType(entityType).build();
        when(tagRepository.findById("tag-9")).thenReturn(Optional.of(tag));
        when(tagAssignmentRepository.findByTagId("tag-9")).thenReturn(Stream.of(entityIds)
                .map(entityId -> TagAssignment.builder().entityId(entityId).build())
                .toList());
    }

    private void auditRunsTheCreate() {
        when(apiAudit.createTag(any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<Tag>>getArgument(4).get());
    }

    private static final Instant TAG_CREATED_AT = Instant.parse("2026-01-10T08:00:00Z");
    private static final Instant FIRST_TAGGED_AT = Instant.parse("2026-11-01T10:00:00Z");
    private static final Instant SECOND_TAGGED_AT = Instant.parse("2026-11-02T11:30:00Z");

    private final Tag envTag = Tag.builder()
            .id("tag-env")
            .key("env")
            .description("Environment")
            .color("#112233")
            .values(List.of("prod", "qa"))
            .entityType(DEVICE)
            .createdAt(TAG_CREATED_AT)
            .createdBy("admin")
            .build();

    private final TagAssignment firstDeviceEnv = deviceAssignment("as-1", "m-1", "tag-env", List.of("prod"),
            FIRST_TAGGED_AT, "alice");
    private final TagAssignment secondDeviceEnv = deviceAssignment("as-2", "m-2", "tag-env", List.of("qa"),
            SECOND_TAGGED_AT, "bob");

    @Test
    void getTagAssignmentsForMachines_twoDevicesSharingATag_eachGetsItsOwnAssignmentNode() {
        // setup
        List<String> machineIds = List.of("m-1", "m-2");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE))
                .thenReturn(List.of(firstDeviceEnv, secondDeviceEnv));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));

        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(machineIds);

        // verifications
        assertThat(result).hasSize(2);
        MachineTag first = result.get(0).get(0);
        MachineTag second = result.get(1).get(0);
        assertThat(first.getId()).isEqualTo("as-1");
        assertThat(second.getId()).isEqualTo("as-2");
        assertThat(first.getValues()).containsExactly("prod");
        assertThat(second.getValues()).containsExactly("qa");
        assertThat(first.getTaggedAt()).isEqualTo(FIRST_TAGGED_AT);
        assertThat(second.getTaggedAt()).isEqualTo(SECOND_TAGGED_AT);
        assertThat(first.getTaggedBy()).isEqualTo("alice");
        assertThat(second.getTaggedBy()).isEqualTo("bob");
        assertThat(first.getTag()).isSameAs(envTag);
        assertThat(second.getTag()).isSameAs(envTag);
    }

    @Test
    void getTagAssignmentsForMachines_tagIsTheStoredDefinition_notTheDevicesValues() {
        // setup
        List<String> machineIds = List.of("m-1");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE))
                .thenReturn(List.of(firstDeviceEnv));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));

        // execution
        Tag definition = tagService.getTagAssignmentsForMachines(machineIds).get(0).get(0).getTag();

        // verifications
        assertThat(definition.getId()).isEqualTo("tag-env");
        assertThat(definition.getKey()).isEqualTo("env");
        assertThat(definition.getDescription()).isEqualTo("Environment");
        assertThat(definition.getColor()).isEqualTo("#112233");
        assertThat(definition.getEntityType()).isEqualTo(DEVICE);
        assertThat(definition.getCreatedAt()).isEqualTo(TAG_CREATED_AT);
        assertThat(definition.getCreatedBy()).isEqualTo("admin");
        assertThat(definition.getValues()).containsExactly("prod", "qa");
    }

    @Test
    void getTagAssignmentsForMachines_oneQueryPerRepository_resultsInMachineIdOrder() {
        // setup
        Tag siteTag = Tag.builder().id("tag-site").key("site").entityType(DEVICE).build();
        TagAssignment secondDeviceSite = deviceAssignment("as-3", "m-2", "tag-site", List.of("hq"), SECOND_TAGGED_AT,
                "bob");
        List<String> machineIds = List.of("m-3", "m-2", "m-1");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE))
                .thenReturn(List.of(firstDeviceEnv, secondDeviceEnv, secondDeviceSite));
        when(tagRepository.findAllById(anyList())).thenReturn(List.of(envTag, siteTag));

        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(machineIds);

        // verifications
        assertThat(result).hasSize(3);
        assertThat(result.get(0)).isEmpty();
        assertThat(result.get(1)).extracting(MachineTag::getId).containsExactly("as-2", "as-3");
        assertThat(result.get(2)).extracting(MachineTag::getId).containsExactly("as-1");
        verify(tagAssignmentRepository).findByEntityIdInAndEntityType(machineIds, DEVICE);
        verify(tagRepository).findAllById(anyList());
    }

    @Test
    void getTagAssignmentsForMachines_noAssignments_oneEmptyListPerMachineWithoutATagQuery() {
        // setup
        List<String> machineIds = List.of("m-1", "m-2");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE)).thenReturn(List.of());

        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(machineIds);

        // verifications
        assertThat(result).containsExactly(List.of(), List.of());
        verify(tagRepository, never()).findAllById(any());
    }

    @Test
    void getTagAssignmentsForMachines_noMachines_emptyWithoutQueries() {
        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(List.of());

        // verifications
        assertThat(result).isEmpty();
        verify(tagAssignmentRepository, never()).findByEntityIdInAndEntityType(any(), any());
        verify(tagRepository, never()).findAllById(any());
    }

    @Test
    void getTagAssignmentsForMachines_assignmentWhoseTagIsGone_skipped() {
        // setup
        TagAssignment orphan = deviceAssignment("as-9", "m-1", "tag-gone", List.of(), FIRST_TAGGED_AT, "alice");
        List<String> machineIds = List.of("m-1");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE))
                .thenReturn(List.of(firstDeviceEnv, orphan));
        when(tagRepository.findAllById(anyList())).thenReturn(List.of(envTag));

        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(machineIds);

        // verifications
        assertThat(result.get(0)).extracting(MachineTag::getId).containsExactly("as-1");
    }

    @Test
    void getTagAssignmentsForMachines_assignmentWithoutValues_emptyValues() {
        // setup
        TagAssignment label = deviceAssignment("as-1", "m-1", "tag-env", null, FIRST_TAGGED_AT, "alice");
        List<String> machineIds = List.of("m-1");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE)).thenReturn(List.of(label));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));

        // execution
        List<List<MachineTag>> result = tagService.getTagAssignmentsForMachines(machineIds);

        // verifications
        assertThat(result.get(0).get(0).getValues()).isEmpty();
    }

    @Test
    void getTagsForMachines_unchanged_definitionIdWithTheDevicesValuesAndTaggedAt() {
        // setup
        List<String> machineIds = List.of("m-1", "m-2");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(machineIds, DEVICE))
                .thenReturn(List.of(firstDeviceEnv, secondDeviceEnv));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));

        // execution
        List<List<Tag>> result = tagService.getTagsForMachines(machineIds);

        // verifications
        Tag first = result.get(0).get(0);
        Tag second = result.get(1).get(0);
        assertThat(first.getId()).isEqualTo("tag-env");
        assertThat(second.getId()).isEqualTo("tag-env");
        assertThat(first.getKey()).isEqualTo("env");
        assertThat(first.getColor()).isEqualTo("#112233");
        assertThat(first.getValues()).containsExactly("prod");
        assertThat(second.getValues()).containsExactly("qa");
        assertThat(first.getCreatedAt()).isEqualTo(FIRST_TAGGED_AT);
        assertThat(second.getCreatedAt()).isEqualTo(SECOND_TAGGED_AT);
        assertThat(first.getCreatedBy()).isEqualTo("alice");
    }

    @Test
    void getMachineTagsByIds_deviceAssignment_theAssignmentWithItsDefinition() {
        // setup
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("as-1"), DEVICE))
                .thenReturn(List.of(firstDeviceEnv));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));

        // execution
        List<MachineTag> result = tagService.getMachineTagsByIds(List.of("as-1"));

        // verifications
        assertThat(result).hasSize(1);
        MachineTag machineTag = result.get(0);
        assertThat(machineTag.getId()).isEqualTo("as-1");
        assertThat(machineTag.getValues()).containsExactly("prod");
        assertThat(machineTag.getTaggedAt()).isEqualTo(FIRST_TAGGED_AT);
        assertThat(machineTag.getTaggedBy()).isEqualTo("alice");
        assertThat(machineTag.getTag()).isSameAs(envTag);
    }

    @Test
    void getMachineTagsByIds_unknownOrNonDeviceAssignment_emptyWithoutATagQuery() {
        // setup
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("missing"), DEVICE)).thenReturn(List.of());

        // execution
        List<MachineTag> result = tagService.getMachineTagsByIds(List.of("missing"));

        // verifications
        assertThat(result).isEmpty();
        verify(tagAssignmentRepository).findByIdInAndEntityType(List.of("missing"), DEVICE);
        verify(tagRepository, never()).findAllById(any());
    }

    @Test
    void getMachineTagsByIds_tagDefinitionGone_skipped() {
        // setup
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("as-1"), DEVICE))
                .thenReturn(List.of(firstDeviceEnv));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of());

        // execution
        List<MachineTag> result = tagService.getMachineTagsByIds(List.of("as-1"));

        // verifications
        assertThat(result).isEmpty();
    }

    @Test
    void getMachineTagsByIds_personLimitedToA_assignmentOnADeviceOfB_isNotFound() {
        signInScopedTo("org-a");
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("as-b"), DEVICE))
                .thenReturn(List.of(deviceAssignment("as-b", "m-b", "tag-env", List.of("prod"), FIRST_TAGGED_AT, "alice")));
        sees();

        assertThat(tagService.getMachineTagsByIds(List.of("as-b"))).isEmpty();
        assertThat(tagService.getTagsForMachine("m-b")).isEmpty();
    }

    @Test
    void getMachineTagsByIds_personLimitedToA_assignmentOnTheirDevice_isFound() {
        signInScopedTo("org-a");
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("as-a"), DEVICE))
                .thenReturn(List.of(deviceAssignment("as-a", "m-a", "tag-env", List.of("prod"), FIRST_TAGGED_AT, "alice")));
        when(tagRepository.findAllById(List.of("tag-env"))).thenReturn(List.of(envTag));
        sees("m-a");

        assertThat(tagService.getMachineTagsByIds(List.of("as-a"))).extracting(MachineTag::getId).containsExactly("as-a");
    }

    @Test
    void tagValues_personLimitedToA_onlyTheValuesAndCountsOfTheirDevices() {
        signInScopedTo("org-a");
        Tag site = Tag.builder().id("tag-site").key("site").entityType(DEVICE).values(List.of("hq", "branch")).build();
        when(tagRepository.findByKeyInAndEntityType(List.of("site"), DEVICE)).thenReturn(List.of(site));
        when(tagRepository.findValuesByKeyAndEntityType("site", DEVICE)).thenReturn(site);
        when(tagAssignmentRepository.findByTagIdInAndEntityType(List.of("tag-site"), DEVICE)).thenReturn(List.of(
                deviceAssignment("as-a", "m-a", "tag-site", List.of("hq"), FIRST_TAGGED_AT, "alice"),
                deviceAssignment("as-b", "m-b", "tag-site", List.of("branch"), FIRST_TAGGED_AT, "bob")));
        sees("m-a");

        assertThat(tagService.getTagValueOptions("site")).extracting(DeviceFilterOption::getValue).containsExactly("hq");
        assertThat(tagService.searchTagValues("site", null, null)).containsExactly("hq");
    }

    @Test
    void tagValues_callerNotLimited_everyDeviceWithoutADeviceLookup() {
        Tag site = Tag.builder().id("tag-site").key("site").entityType(DEVICE).values(List.of("hq", "branch")).build();
        when(tagRepository.findValuesByKeyAndEntityType("site", DEVICE)).thenReturn(site);

        assertThat(tagService.searchTagValues("site", null, null)).containsExactly("hq", "branch");
        verifyNoInteractions(machineRepository);
    }

    @Test
    void tagLists_personLimitedToA_keysOfTheTenantWithTheValuesOfTheirDevicesOnly() {
        signInScopedTo("org-a");
        Tag site = Tag.builder().id("tag-site").key("site").entityType(DEVICE).values(List.of("hq", "branch")).build();
        Tag label = Tag.builder().id("tag-label").key("label").entityType(DEVICE).build();
        when(tagRepository.findByEntityType(DEVICE)).thenReturn(List.of(site, label));
        when(tagRepository.findByEntityTypeAndKeyContainingIgnoreCase(DEVICE, "si")).thenReturn(List.of(site));
        when(tagAssignmentRepository.findByTagIdInAndEntityType(anyList(), any())).thenReturn(List.of(
                deviceAssignment("as-a", "m-a", "tag-site", List.of("hq"), FIRST_TAGGED_AT, "alice"),
                deviceAssignment("as-b", "m-b", "tag-site", List.of("branch"), FIRST_TAGGED_AT, "bob")));
        sees("m-a");

        List<Tag> listed = tagService.listTags();
        List<Tag> ofDevices = tagService.findByEntityType(DEVICE);
        List<Tag> suggested = tagService.searchTagKeys("si", null);

        assertThat(listed).extracting(Tag::getKey).containsExactly("site", "label");
        assertThat(listed).extracting(Tag::getValues).containsExactly(List.of("hq"), null);
        assertThat(ofDevices).extracting(Tag::getValues).containsExactly(List.of("hq"), null);
        assertThat(suggested).extracting(Tag::getValues).containsExactly(List.of("hq"));
        assertThat(site.getValues()).containsExactly("hq", "branch");
    }

    @Test
    void tagLists_personLimitedToA_tagOfAnotherEntityTypeKeepsItsValues() {
        signInScopedTo("org-a");
        Tag topic = Tag.builder().id("tag-topic").key("topic").entityType(KNOWLEDGE_ARTICLE)
                .values(List.of("vpn")).build();
        when(tagRepository.findByEntityType(KNOWLEDGE_ARTICLE)).thenReturn(List.of(topic));

        assertThat(tagService.findByEntityType(KNOWLEDGE_ARTICLE)).containsExactly(topic);
        verifyNoInteractions(tagAssignmentRepository, machineRepository);
    }

    @Test
    void tagLists_callerNotLimited_storedTagsWithoutAnAssignmentOrDeviceLookup() {
        Tag site = Tag.builder().id("tag-site").key("site").entityType(DEVICE).values(List.of("hq", "branch")).build();
        when(tagRepository.findByEntityType(DEVICE)).thenReturn(List.of(site));

        assertThat(tagService.listTags()).containsExactly(site);
        assertThat(tagService.findByEntityType(DEVICE)).containsExactly(site);
        assertThat(tagService.searchTagKeys(null, null)).containsExactly(site);
        verifyNoInteractions(tagAssignmentRepository, machineRepository);
    }

    @Test
    void updateAndDeleteTag_personLimitedToSomeCustomers_refusedAndNothingChanged() {
        signInScopedTo("org-a");

        assertThatThrownBy(() -> tagService.updateTag("tag-site", "renamed", null, null))
                .isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> tagService.deleteTag("tag-site"))
                .isExactlyInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(tagRepository, tagAssignmentRepository, apiAudit);
    }

    @Test
    void findById_personLimitedToA_deviceTagWithTheValuesOfTheirDevicesOnly() {
        // setup
        signInScopedTo("org-a");
        Tag purpose = Tag.builder().id("tag-purpose").key("purpose").entityType(DEVICE)
                .values(List.of("qa_manual", "auto_test", "office")).build();
        when(tagRepository.findById("tag-purpose")).thenReturn(Optional.of(purpose));
        when(tagAssignmentRepository.findByTagIdInAndEntityType(List.of("tag-purpose"), DEVICE)).thenReturn(List.of(
                deviceAssignment("as-a", "m-a", "tag-purpose", List.of("office"), FIRST_TAGGED_AT, "alice"),
                deviceAssignment("as-b", "m-b", "tag-purpose", List.of("qa_manual", "auto_test"), FIRST_TAGGED_AT,
                        "bob")));
        sees("m-a");

        // execution
        Optional<Tag> found = tagService.findById("tag-purpose");

        // verifications
        assertThat(found).get().extracting(Tag::getKey, Tag::getValues)
                .containsExactly("purpose", List.of("office"));
        assertThat(purpose.getValues()).containsExactly("qa_manual", "auto_test", "office");
    }

    @Test
    void findById_personLimitedToANoValueOnTheirDevices_deviceTagWithNoValues() {
        // setup
        signInScopedTo("org-a");
        Tag purpose = Tag.builder().id("tag-purpose").key("purpose").entityType(DEVICE)
                .values(List.of("qa_manual", "auto_test")).build();
        when(tagRepository.findById("tag-purpose")).thenReturn(Optional.of(purpose));
        when(tagAssignmentRepository.findByTagIdInAndEntityType(List.of("tag-purpose"), DEVICE)).thenReturn(List.of(
                deviceAssignment("as-b", "m-b", "tag-purpose", List.of("qa_manual", "auto_test"), FIRST_TAGGED_AT,
                        "bob")));
        sees();

        // execution
        Optional<Tag> found = tagService.findById("tag-purpose");

        // verifications
        assertThat(found).get().extracting(Tag::getValues).isEqualTo(List.of());
    }

    @Test
    void findById_personLimitedToA_tagOfAnotherEntityTypeAsStored() {
        // setup
        signInScopedTo("org-a");
        Tag topic = Tag.builder().id("tag-topic").key("topic").entityType(KNOWLEDGE_ARTICLE)
                .values(List.of("vpn")).build();
        when(tagRepository.findById("tag-topic")).thenReturn(Optional.of(topic));

        // execution
        Optional<Tag> found = tagService.findById("tag-topic");

        // verifications
        assertThat(found).containsSame(topic);
        verifyNoInteractions(tagAssignmentRepository, machineRepository);
    }

    @Test
    void findById_callerNotLimitedOrModeOff_storedTagWithoutAnAssignmentOrDeviceLookup() {
        // setup
        Tag purpose = Tag.builder().id("tag-purpose").key("purpose").entityType(DEVICE)
                .values(List.of("qa_manual", "auto_test")).build();
        when(tagRepository.findById("tag-purpose")).thenReturn(Optional.of(purpose));

        // execution
        Optional<Tag> found = tagService.findById("tag-purpose");

        // verifications
        assertThat(found).containsSame(purpose);
        verifyNoInteractions(tagAssignmentRepository, machineRepository);
    }

    @Test
    void findById_unknownTag_empty() {
        signInScopedTo("org-a");
        when(tagRepository.findById("missing")).thenReturn(Optional.empty());

        assertThat(tagService.findById("missing")).isEmpty();
        verifyNoInteractions(tagAssignmentRepository, machineRepository);
    }

    @Test
    void machineTags_personLimitedToA_tagUnderTheAssignmentWithTheValuesOfTheirDevicesOnly() {
        // setup
        signInScopedTo("org-a");
        Tag purpose = Tag.builder().id("tag-purpose").key("purpose").entityType(DEVICE)
                .values(List.of("qa_manual", "office")).build();
        TagAssignment onA = deviceAssignment("as-a", "m-a", "tag-purpose", List.of("office"), FIRST_TAGGED_AT,
                "alice");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(List.of("m-a"), DEVICE)).thenReturn(List.of(onA));
        when(tagAssignmentRepository.findByIdInAndEntityType(List.of("as-a"), DEVICE)).thenReturn(List.of(onA));
        when(tagRepository.findAllById(List.of("tag-purpose"))).thenReturn(List.of(purpose));
        when(tagAssignmentRepository.findByTagIdInAndEntityType(List.of("tag-purpose"), DEVICE)).thenReturn(List.of(
                onA, deviceAssignment("as-b", "m-b", "tag-purpose", List.of("qa_manual"), FIRST_TAGGED_AT, "bob")));
        sees("m-a");

        // execution
        List<List<MachineTag>> perMachine = tagService.getTagAssignmentsForMachines(List.of("m-a"));
        List<MachineTag> byId = tagService.getMachineTagsByIds(List.of("as-a"));

        // verifications
        assertThat(perMachine.getFirst()).extracting(machineTag -> machineTag.getTag().getValues())
                .containsExactly(List.of("office"));
        assertThat(byId).extracting(machineTag -> machineTag.getTag().getValues())
                .containsExactly(List.of("office"));
    }

    @Test
    void machineTags_callerNotLimitedOrModeOff_storedTagUnderTheAssignment() {
        // setup
        Tag purpose = Tag.builder().id("tag-purpose").key("purpose").entityType(DEVICE)
                .values(List.of("qa_manual", "office")).build();
        TagAssignment onA = deviceAssignment("as-a", "m-a", "tag-purpose", List.of("office"), FIRST_TAGGED_AT,
                "alice");
        when(tagAssignmentRepository.findByEntityIdInAndEntityType(List.of("m-a"), DEVICE)).thenReturn(List.of(onA));
        when(tagRepository.findAllById(List.of("tag-purpose"))).thenReturn(List.of(purpose));

        // execution
        List<List<MachineTag>> perMachine = tagService.getTagAssignmentsForMachines(List.of("m-a"));

        // verifications
        assertThat(perMachine.getFirst()).extracting(MachineTag::getTag).containsExactly(purpose);
        verify(tagAssignmentRepository, never()).findByTagIdInAndEntityType(anyList(), any());
        verifyNoInteractions(machineRepository);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void sees(String... machineIds) {
        when(machineRepository.findByMachineIdIn(any())).thenReturn(java.util.Arrays.stream(machineIds).map(id -> {
            Machine machine = new Machine();
            machine.setMachineId(id);
            return machine;
        }).toList());
    }

    private static TagAssignment deviceAssignment(String id, String machineId, String tagId, List<String> values,
                                                  Instant taggedAt, String taggedBy) {
        return TagAssignment.builder()
                .id(id)
                .entityId(machineId)
                .tagId(tagId)
                .entityType(DEVICE)
                .values(values)
                .taggedAt(taggedAt)
                .taggedBy(taggedBy)
                .build();
    }
}
