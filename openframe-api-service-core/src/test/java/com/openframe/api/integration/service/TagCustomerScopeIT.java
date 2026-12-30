package com.openframe.api.integration.service;

import com.openframe.access.SecurityContextCustomerScope.MissingCaller;
import com.openframe.access.SecurityContextCustomerScope;
import com.openframe.api.dto.device.MachineTag;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.TagService;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.config.TenantIsolationAutoConfiguration;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.device.CustomMachineRepositoryImpl;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static com.openframe.api.security.AccessAuthentications.customers;
import static com.openframe.api.security.AccessAuthentications.enforce;
import static com.openframe.data.document.tag.TagEntityType.DEVICE;
import static com.openframe.data.document.tag.TagEntityType.KNOWLEDGE_ARTICLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Device tag values and the tag definition changes for a person limited to customer A, with the customer filter of
 * {@code openframe.access.mode=enforce}, in a tenant whose customer B tags its devices with values A does not use.
 */
@SpringBootTest(
        classes = TagCustomerScopeIT.TagsApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "openframe.tenant-isolation.enabled=true")
@org.junit.jupiter.api.Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@MockitoBean(types = KnowledgeBaseItemRepository.class)
class TagCustomerScopeIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-a";
    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final String MACHINE_OF_A = "tag-scope-a";
    private static final String MACHINE_OF_B = "tag-scope-b";

    @Autowired
    private TagService tagService;

    @Autowired
    private MongoTemplate mongoTemplate;

    private String siteId;

    /** The tag service on Mongo, with the customer filter as {@code enforce} wires it. */
    @SpringBootConfiguration
    @ImportAutoConfiguration({MongoAutoConfiguration.class, DataMongoAutoConfiguration.class,
            DataMongoRepositoriesAutoConfiguration.class, JacksonAutoConfiguration.class})
    @EnableMongoRepositories(basePackages = "com.openframe.data.repository",
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = {".*\\.TagRepository", ".*\\.TagAssignmentRepository", ".*\\.MachineRepository"}))
    @Import({TagService.class, CustomMachineRepositoryImpl.class, ClientVersionThreshold.class,
            TenantIsolationAutoConfiguration.class})
    static class TagsApp {

        @Bean
        TenantIdProvider tenantIdProvider() {
            return () -> TENANT_ID;
        }

        @Bean
        ApiAudit apiAudit() {
            return Mockito.mock(ApiAudit.class);
        }

        @Bean
        SecurityContextCustomerScope securityContextCustomerScope() {
            return new SecurityContextCustomerScope(MissingCaller.LOG);
        }
    }

    @BeforeEach
    void storeTagsOfDevicesOfBothCustomers() {
        mongoTemplate.remove(new Query(), Tag.class);
        mongoTemplate.remove(new Query(), TagAssignment.class);
        mongoTemplate.getCollection("machines").deleteMany(new org.bson.Document("machineId",
                new org.bson.Document("$in", List.of(MACHINE_OF_A, MACHINE_OF_B))));

        mongoTemplate.insert(machine(MACHINE_OF_A, ORG_A));
        mongoTemplate.insert(machine(MACHINE_OF_B, ORG_B));
        siteId = mongoTemplate.insert(tag("site", DEVICE, List.of("hq", "branch", "shared"))).getId();
        mongoTemplate.insert(tag("label", DEVICE, null));
        mongoTemplate.insert(tag("topic", KNOWLEDGE_ARTICLE, List.of("vpn")));
        mongoTemplate.insert(assignment(MACHINE_OF_A, siteId, List.of("hq", "shared")));
        mongoTemplate.insert(assignment(MACHINE_OF_B, siteId, List.of("branch", "shared")));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tagLists_personLimitedToA_everyKeyWithOnlyTheValuesOnTheirDevices() {
        // setup
        signIn(limitedToA());

        // execution
        List<Tag> tags = tagService.listTags();
        List<Tag> ofDevices = tagService.findByEntityType(DEVICE);
        List<Tag> suggested = tagService.searchTagKeys("sit", null);
        List<Tag> ofArticles = tagService.findByEntityType(KNOWLEDGE_ARTICLE);

        // verifications
        assertThat(tags).extracting(Tag::getKey, Tag::getValues)
                .containsExactlyInAnyOrder(tuple("site", List.of("hq", "shared")), tuple("label", null));
        assertThat(ofDevices).extracting(Tag::getKey, Tag::getValues)
                .containsExactlyInAnyOrder(tuple("site", List.of("hq", "shared")), tuple("label", null));
        assertThat(suggested).extracting(Tag::getKey, Tag::getValues)
                .containsExactly(tuple("site", List.of("hq", "shared")));
        assertThat(ofArticles).extracting(Tag::getValues).containsExactly(List.of("vpn"));
        assertThat(tagService.searchTagValues("site", null, null)).containsExactly("hq", "shared");
    }

    @Test
    void tagLists_callerWithEveryCustomer_everyStoredValue() {
        // setup
        signIn(enforce("admin-1", BuiltInRole.ADMIN));

        // execution
        List<Tag> tags = tagService.listTags();
        List<Tag> suggested = tagService.searchTagKeys(null, null);

        // verifications
        assertThat(tags).extracting(Tag::getKey, Tag::getValues)
                .containsExactlyInAnyOrder(tuple("site", List.of("hq", "branch", "shared")), tuple("label", null));
        assertThat(suggested).extracting(Tag::getKey, Tag::getValues)
                .containsExactlyInAnyOrder(tuple("site", List.of("hq", "branch", "shared")), tuple("label", null));
    }

    @Test
    void renameAndDelete_personLimitedToA_refusedAndTheTagAndItsAssignmentsKept() {
        // setup
        signIn(limitedToA());

        // execution
        assertThatThrownBy(() -> tagService.updateTag(siteId, "location", null, null))
                .isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> tagService.deleteTag(siteId))
                .isExactlyInstanceOf(AccessDeniedException.class);

        // verifications
        SecurityContextHolder.clearContext();
        assertThat(mongoTemplate.findById(siteId, Tag.class)).extracting(Tag::getKey).isEqualTo("site");
        assertThat(mongoTemplate.count(new Query(), TagAssignment.class)).isEqualTo(2);
    }

    @Test
    void renameAndDelete_callerWithEveryCustomer_done() {
        // setup
        signIn(enforce("admin-1", BuiltInRole.ADMIN));

        // execution
        tagService.updateTag(siteId, "location", null, null);
        TagService.DeletedTag deleted = tagService.deleteTag(siteId);

        // verifications
        assertThat(deleted.removedAssignments()).isEqualTo(2);
        SecurityContextHolder.clearContext();
        assertThat(mongoTemplate.findById(siteId, Tag.class)).isNull();
        assertThat(mongoTemplate.count(new Query(), TagAssignment.class)).isZero();
    }

    @Test
    void tagById_personLimitedToA_onlyTheValuesOnTheirDevicesAsInTheList() {
        // setup
        signIn(limitedToA());

        // execution
        Tag byId = tagService.findById(siteId).orElseThrow();
        List<List<MachineTag>> machineTags = tagService.getTagAssignmentsForMachines(List.of(MACHINE_OF_A));

        // verifications
        assertThat(byId.getValues()).containsExactly("hq", "shared");
        assertThat(machineTags.getFirst()).extracting(machineTag -> machineTag.getTag().getValues())
                .containsExactly(List.of("hq", "shared"));
    }

    @Test
    void tagById_callerWithEveryCustomer_everyStoredValue() {
        // setup
        signIn(enforce("admin-1", BuiltInRole.ADMIN));

        // execution
        Tag byId = tagService.findById(siteId).orElseThrow();

        // verifications
        assertThat(byId.getValues()).containsExactly("hq", "branch", "shared");
    }

    private static Authentication limitedToA() {
        return enforce("tech-a", BuiltInRole.TECHNICIAN.getId(), BuiltInRole.TECHNICIAN.getTemplateLevels(),
                customers(ORG_A));
    }

    private static void signIn(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static Machine machine(String machineId, String organizationId) {
        Machine machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(machineId);
        machine.setOrganizationId(organizationId);
        return machine;
    }

    private static Tag tag(String key, TagEntityType entityType, List<String> values) {
        return Tag.builder().tenantId(TENANT_ID).key(key).entityType(entityType).values(values).build();
    }

    private static TagAssignment assignment(String machineId, String tagId, List<String> values) {
        return TagAssignment.builder().tenantId(TENANT_ID).entityId(machineId).tagId(tagId).entityType(DEVICE)
                .values(values).build();
    }
}
