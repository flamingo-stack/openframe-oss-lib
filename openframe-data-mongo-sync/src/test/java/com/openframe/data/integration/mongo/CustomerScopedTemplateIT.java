package com.openframe.data.integration.mongo;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.annotation.Id;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.convert.DefaultDbRefResolver;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The customer filter of {@link TenantAwareMongoTemplate} against a real Mongo: reads, by-id reads, counts,
 * aggregations, updates, deletes and writes of a {@link CustomerScoped} collection for a caller limited to customer
 * A, and no change at all for a caller who is not limited.
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomerScopedTemplateIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final String A = "org-a";
    private static final String B = "org-b";
    private static final String C = "org-c";

    /** The restriction the provider answers with; empty for a caller with every customer. */
    private static final AtomicReference<Optional<Set<String>>> RESTRICTION = new AtomicReference<>(Optional.empty());

    /** The person behind the call, for the owner exception; empty for none. */
    private static final AtomicReference<Optional<String>> CALLER = new AtomicReference<>(Optional.empty());

    private static final CustomerScopeProvider PROVIDER = new CustomerScopeProvider() {
        @Override
        public Optional<Set<String>> restriction() {
            return RESTRICTION.get();
        }

        @Override
        public Optional<String> callerId() {
            return CALLER.get();
        }

        @Override
        public RuntimeException outsideScope(String collection) {
            return new IllegalStateException("outside scope: " + collection);
        }
    };

    private static MongoClient client;
    private static MongoTemplate raw;
    private static TenantAwareMongoTemplate template;

    @BeforeAll
    static void setUp() {
        String uri = System.getProperty("mongo.external.uri");
        if (uri == null) {
            if (!MONGO.isRunning()) {
                MONGO.start();
            }
            uri = MONGO.getConnectionString() + "/?directConnection=true";
        }
        client = MongoClients.create(uri);
        MongoDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, "customer-scope");
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext context = new MongoMappingContext();
        context.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        context.setInitialEntitySet(Set.of(Device.class, Schedule.class, Chat.class, TimeEntry.class, Approval.class,
                Attachment.class, Person.class, Policy.class, Plan.class, Ticket.class));
        context.afterPropertiesSet();
        MappingMongoConverter converter = new MappingMongoConverter(new DefaultDbRefResolver(factory), context);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        raw = new MongoTemplate(factory, converter);
        template = new TenantAwareMongoTemplate(factory, converter, () -> TENANT);
        template.setCustomerScopeProvider(() -> PROVIDER);
    }

    @AfterAll
    static void tearDown() {
        client.close();
    }

    @BeforeEach
    void seed() {
        RESTRICTION.set(Optional.empty());
        raw.remove(new Query(), Device.class);
        raw.remove(new Query(), Schedule.class);
        raw.remove(new Query(), Chat.class);
        raw.remove(new Query(), TimeEntry.class);
        raw.remove(new Query(), Approval.class);
        raw.remove(new Query(), Attachment.class);
        raw.remove(new Query(), Person.class);
        raw.remove(new Query(), Policy.class);
        raw.remove(new Query(), Plan.class);
        raw.remove(new Query(), Ticket.class);
        CALLER.set(Optional.empty());
        raw.insert(new Device("d-a1", TENANT, A, "alpha"));
        raw.insert(new Device("d-a2", TENANT, A, "beta"));
        raw.insert(new Device("d-b1", TENANT, B, "alpha"));
        raw.insert(new Device("d-none", TENANT, null, "alpha"));
        raw.insert(new Schedule("s-a", TENANT, List.of(A)));
        raw.insert(new Schedule("s-ab", TENANT, List.of(A, B)));
        raw.insert(new Schedule("s-all", TENANT, List.of()));
        raw.insert(new Chat("c-a", TENANT, A));
        raw.insert(new Chat("c-b", TENANT, B));
        raw.insert(new Chat("c-staff", TENANT, (Owner) null));
    }

    private static void limitTo(String... organizationIds) {
        RESTRICTION.set(Optional.of(Set.of(organizationIds)));
    }

    private static List<String> ids(List<? extends HasId> records) {
        return records.stream().map(HasId::getId).sorted().toList();
    }

    @Test
    @DisplayName("Given a caller with every customer, when the collection is read, then every record comes back")
    void unrestricted_readsEverything() {
        assertThat(ids(template.find(new Query(), Device.class))).containsExactly("d-a1", "d-a2", "d-b1", "d-none");
        assertThat(ids(template.findAll(Schedule.class))).containsExactly("s-a", "s-ab", "s-all");
    }

    @Test
    @DisplayName("Given a caller limited to A, when devices are listed, counted or read by id, then only A's come back")
    void restricted_readsOnlyOwnCustomers() {
        limitTo(A);

        assertThat(ids(template.find(new Query(), Device.class))).containsExactly("d-a1", "d-a2");
        assertThat(ids(template.findAll(Device.class))).containsExactly("d-a1", "d-a2");
        assertThat(template.count(new Query(), Device.class)).isEqualTo(2);
        assertThat(template.count(new Query(), "scope_devices")).isEqualTo(2);
        assertThat(template.findById("d-b1", Device.class)).isNull();
        assertThat(template.findById("d-a1", Device.class)).isNotNull();
        assertThat(template.exists(Query.query(Criteria.where("_id").is("d-b1")), Device.class)).isFalse();
        assertThat(template.findDistinct(new Query(), "organizationId", Device.class, String.class))
                .containsExactly(A);
    }

    @Test
    @DisplayName("Given a caller limited to A, when the query names customer B or already has an $and, then B stays out")
    void restricted_keepsExistingCriteria() {
        limitTo(A);

        Query askingForB = Query.query(Criteria.where("organizationId").is(B));
        assertThat(template.find(askingForB, Device.class)).isEmpty();

        Query withAnd = new Query(new Criteria().andOperator(Criteria.where("name").is("alpha")))
                .with(Sort.by("_id")).limit(10);
        assertThat(ids(template.find(withAnd, Device.class))).containsExactly("d-a1");

        Query reused = Query.query(Criteria.where("name").is("alpha"));
        assertThat(template.count(reused, Device.class)).isEqualTo(1);
        assertThat(ids(template.find(reused, Device.class))).containsExactly("d-a1");
    }

    @Test
    @DisplayName("Given a caller limited to A, when a derived (fluent) query runs, then only A's records come back")
    void restricted_fluentQuery() {
        limitTo(A);

        List<Device> alpha = template.query(Device.class)
                .matching(Query.query(Criteria.where("name").is("alpha")))
                .all();

        assertThat(ids(alpha)).containsExactly("d-a1");
    }

    @Test
    @DisplayName("Given a caller limited to A, when an aggregation counts devices per customer, then only A is counted")
    void restricted_aggregation() {
        limitTo(A);

        Aggregation perCustomer = Aggregation.newAggregation(Aggregation.group("organizationId").count().as("n"));
        List<Document> rows = template.aggregate(perCustomer, "scope_devices", Document.class).getMappedResults();
        List<Document> typed = template.aggregate(
                Aggregation.newAggregation(Device.class, Aggregation.group("organizationId").count().as("n")),
                Document.class).getMappedResults();

        assertThat(rows).extracting(row -> row.get("_id")).containsExactly(A);
        assertThat(typed).extracting(row -> row.get("_id")).containsExactly(A);
    }

    @Test
    @DisplayName("Given a caller limited to A, when updating or deleting everything, then B's records are untouched")
    void restricted_updatesAndDeletes() {
        limitTo(A);

        template.updateMulti(new Query(), Update.update("name", "renamed"), Device.class);
        template.remove(Query.query(Criteria.where("_id").in("d-a2", "d-b1")), Device.class);

        RESTRICTION.set(Optional.empty());
        assertThat(raw.findById("d-b1", Device.class).getName()).isEqualTo("alpha");
        assertThat(raw.findById("d-a1", Device.class).getName()).isEqualTo("renamed");
        assertThat(raw.findById("d-a2", Device.class)).isNull();
        assertThat(raw.findById("d-b1", Device.class)).isNotNull();
    }

    @Test
    @DisplayName("Given a caller limited to A, when a record of B or with no customer is written, then the write is refused")
    void restricted_refusesWritesOutsideScope() {
        limitTo(A);

        assertThatThrownBy(() -> template.save(new Device("d-new", TENANT, B, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.insert(new Device("d-new", TENANT, null, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.insert(List.of(new Device("d-new", TENANT, B, "x")), Device.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.save(new Schedule("s-new", TENANT, List.of(A, B))))
                .isInstanceOf(IllegalStateException.class);

        template.save(new Device("d-new", TENANT, A, "x"));
        template.save(new Schedule("s-new", TENANT, List.of(A)));
        assertThat(raw.findById("d-new", Device.class)).isNotNull();
        assertThat(raw.findById("s-new", Schedule.class)).isNotNull();
    }

    @Test
    @DisplayName("Given a caller limited to A, when records that name several customers are read, then only those wholly inside A come back")
    void restricted_manyCustomers() {
        limitTo(A);

        assertThat(ids(template.findAll(Schedule.class))).containsExactly("s-a");
        assertThat(template.findById("s-ab", Schedule.class)).isNull();
    }

    @Test
    @DisplayName("Given a collection whose unlinked records are visible to all, when a caller limited to A reads it, then A's and the unlinked records come back")
    void restricted_unlinkedVisible() {
        limitTo(A);

        assertThat(ids(template.findAll(Chat.class))).containsExactly("c-a", "c-staff");
        template.save(new Chat("c-new", TENANT, (Owner) null));
    }

    @Test
    @DisplayName("Given records without a customer (field missing, null, or an empty list), when a caller limited to A reads them, then none comes back; a caller with every customer sees them")
    void recordsWithoutCustomer_onlyForEveryCustomer() {
        raw.insert(new Document("_id", "d-missing").append("tenantId", TENANT).append("name", "alpha"), "scope_devices");
        raw.insert(new Document("_id", "s-missing").append("tenantId", TENANT), "scope_schedules");

        limitTo(A);
        assertThat(ids(template.findAll(Device.class))).doesNotContain("d-missing", "d-none");
        assertThat(template.findById("d-missing", Device.class)).isNull();
        assertThat(ids(template.findAll(Schedule.class))).doesNotContain("s-missing", "s-all");
        assertThat(template.count(Query.query(Criteria.where("name").is("alpha")), Device.class)).isEqualTo(1);

        RESTRICTION.set(Optional.empty());
        assertThat(ids(template.findAll(Device.class))).contains("d-missing", "d-none");
        assertThat(ids(template.findAll(Schedule.class))).contains("s-missing", "s-all");
    }

    @Test
    @DisplayName("Given a caller limited to no customer at all, when devices are listed, then nothing comes back")
    void restrictedToNothing_readsNothing() {
        RESTRICTION.set(Optional.of(Set.of()));

        assertThat(template.find(new Query(), Device.class)).isEmpty();
    }

    @Test
    @DisplayName("Given time entries without a customer, when a caller limited to A reads them, then only their own comes back and only their own can be written")
    void ownTimeEntryWithoutCustomer_visibleToItsAuthorOnly() {
        raw.insert(TimeEntry.builder().id("t-own").tenantId(TENANT).userId("user-me").build());
        raw.insert(TimeEntry.builder().id("t-other").tenantId(TENANT).userId("user-other").build());
        raw.insert(TimeEntry.builder().id("t-a").tenantId(TENANT).userId("user-other").organizationId(A).build());
        limitTo(A);
        CALLER.set(Optional.of("user-me"));

        assertThat(template.findAll(TimeEntry.class)).extracting(TimeEntry::getId).containsExactlyInAnyOrder("t-own", "t-a");
        assertThat(template.findById("t-other", TimeEntry.class)).isNull();
        template.save(TimeEntry.builder().id("t-new").tenantId(TENANT).userId("user-me").build());
        assertThatThrownBy(() -> template.save(TimeEntry.builder().id("t-x").tenantId(TENANT).userId("user-other").build()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Given tool approvals without a customer, when a caller limited to A reads them, then only the ones they asked for come back")
    void ownApprovalWithoutCustomer_visibleToItsRequesterOnly() {
        raw.insert(new Approval("ap-own", TENANT, null, "user-me"));
        raw.insert(new Approval("ap-other", TENANT, null, "user-other"));
        raw.insert(new Approval("ap-b", TENANT, B, "user-me"));
        limitTo(A);
        CALLER.set(Optional.of("user-me"));

        assertThat(ids(template.findAll(Approval.class))).containsExactly("ap-own");
        assertThat(template.count(new Query(), Approval.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Given chat attachments without a customer, when a caller limited to A reads them, then only the ones they uploaded come back; with no known caller, none")
    void ownAttachmentWithoutCustomer_visibleToItsUploaderOnly() {
        raw.insert(new Attachment("at-own", TENANT, null, "user-me"));
        raw.insert(new Attachment("at-other", TENANT, null, "user-other"));
        raw.insert(new Attachment("at-a", TENANT, A, "user-other"));
        limitTo(A);
        CALLER.set(Optional.of("user-me"));

        assertThat(ids(template.findAll(Attachment.class))).containsExactly("at-a", "at-own");

        CALLER.set(Optional.empty());
        assertThat(ids(template.findAll(Attachment.class))).containsExactly("at-a");
    }

    @Test
    @DisplayName("Given people who belong to several customers, when a caller limited to A reads them, then everyone who belongs to A comes back, and nobody without A")
    void anyOf_personBelongingToOneOfTheCallersCustomers() {
        raw.insert(new Person("p-ab", TENANT, List.of(A, B)));
        raw.insert(new Person("p-b", TENANT, List.of(B)));
        raw.insert(new Person("p-none", TENANT, List.of()));
        limitTo(A);

        assertThat(ids(template.findAll(Person.class))).containsExactly("p-ab");
        template.save(new Person("p-new", TENANT, List.of(A, C)));
        assertThatThrownBy(() -> template.save(new Person("p-x", TENANT, List.of(C))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Given a tenant default and per-customer settings, when a caller limited to A reads them, then the default and A's come back, and the default cannot be changed")
    void unlinkedReadOnly_tenantDefaultReadableNotWritable() {
        raw.insert(new Policy("pol-default", TENANT, null));
        raw.insert(new Policy("pol-a", TENANT, A));
        raw.insert(new Policy("pol-b", TENANT, B));
        limitTo(A);

        assertThat(ids(template.findAll(Policy.class))).containsExactly("pol-a", "pol-default");
        template.save(new Policy("pol-a", TENANT, A));
        assertThatThrownBy(() -> template.save(new Policy("pol-default", TENANT, null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Given a caller limited to A and B, when they save a plan for all devices, then it is stored as their customers (decision 5); a plan naming customers is kept")
    void fillEmptyWithScope_allDevicesBecomesTheCallersCustomers() {
        limitTo(A, B);

        template.save(new Plan("plan-all", TENANT, null));
        template.save(new Plan("plan-a", TENANT, new Target(List.of(A))));

        RESTRICTION.set(Optional.empty());
        assertThat(raw.findById("plan-all", Plan.class).getTarget().getOrganizationIds()).containsExactly(A, B);
        assertThat(raw.findById("plan-a", Plan.class).getTarget().getOrganizationIds()).containsExactly(A);
    }

    @Test
    @DisplayName("Given tickets without a customer, when a caller limited to A reads them, then only the one assigned to them comes back")
    void ticketWithoutCustomer_visibleToItsAssigneeOnly() {
        raw.insert(Ticket.builder().id("tk-mine").tenantId(TENANT).assignedTo("user-me").build());
        raw.insert(Ticket.builder().id("tk-other").tenantId(TENANT).assignedTo("user-other").build());
        raw.insert(Ticket.builder().id("tk-unassigned").tenantId(TENANT).build());
        limitTo(A);
        CALLER.set(Optional.of("user-me"));

        assertThat(template.findAll(Ticket.class)).extracting(Ticket::getId).containsExactly("tk-mine");
    }

    @Test
    @DisplayName("Given a caller limited to A, when a bulk updates and removes everything, then only A's records change, and a bulk insert of B is refused")
    void bulkOps_carryTheCustomerFilter() {
        limitTo(A);

        template.bulkOps(BulkOperations.BulkMode.UNORDERED, Device.class)
                .updateMulti(new Query(), Update.update("name", "bulk"))
                .remove(Query.query(Criteria.where("_id").is("d-b1")))
                .execute();
        assertThatThrownBy(() -> template.bulkOps(BulkOperations.BulkMode.UNORDERED, "scope_devices")
                .insert(new Device("d-new", TENANT, B, "x")))
                .isInstanceOf(IllegalStateException.class);

        RESTRICTION.set(Optional.empty());
        assertThat(raw.findById("d-a1", Device.class).getName()).isEqualTo("bulk");
        assertThat(raw.findById("d-b1", Device.class)).isNotNull();
        assertThat(raw.findById("d-b1", Device.class).getName()).isEqualTo("alpha");
    }

    @Test
    @DisplayName("Given a caller limited to A, when the raw collection of a customer-linked collection is asked for, then it is refused; a caller with every customer gets it")
    void getCollection_refusedForALimitedCaller() {
        limitTo(A);
        assertThatThrownBy(() -> template.getCollection("scope_devices")).isInstanceOf(IllegalStateException.class);

        RESTRICTION.set(Optional.empty());
        assertThat(template.getCollection("scope_devices").countDocuments()).isEqualTo(4);
    }

    @Test
    @DisplayName("Given a caller limited to A, when the fluent aggregation counts devices per customer, then only A is counted")
    void aggregateAndReturn_carriesTheCustomerFilter() {
        limitTo(A);

        List<Document> rows = template.aggregateAndReturn(Document.class)
                .inCollection("scope_devices")
                .by(Aggregation.newAggregation(Aggregation.group("organizationId").count().as("n")))
                .all().getMappedResults();
        List<Document> typed = template.aggregateAndReturn(Document.class)
                .by(Aggregation.newAggregation(Device.class, Aggregation.group("organizationId").count().as("n")))
                .all().getMappedResults();

        assertThat(rows).extracting(row -> row.get("_id")).containsExactly(A);
        assertThat(typed).extracting(row -> row.get("_id")).containsExactly(A);
    }

    /** A record with an id, for the assertions. */
    interface HasId {
        String getId();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped
    @org.springframework.data.mongodb.core.mapping.Document("scope_devices")
    static class Device implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
        private String name;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(field = "organizationIds", many = true)
    @org.springframework.data.mongodb.core.mapping.Document("scope_schedules")
    static class Schedule implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private List<String> organizationIds;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(field = "owner.organizationId", unlinkedVisible = true)
    @org.springframework.data.mongodb.core.mapping.Document("scope_chats")
    static class Chat implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private Owner owner;

        Chat(String id, String tenantId, String organizationId) {
            this(id, tenantId, new Owner(organizationId));
        }
    }

    /** A person who may belong to several customers, as a contact profile is declared in saas-lib. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(field = "organizationIds", many = true, anyOf = true)
    @org.springframework.data.mongodb.core.mapping.Document("scope_people")
    static class Person implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private List<String> organizationIds;
    }

    /** A tenant default with per-customer overrides, as a remote access policy is declared in saas-lib. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(unlinkedReadOnly = true)
    @org.springframework.data.mongodb.core.mapping.Document("scope_policies")
    static class Policy implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
    }

    /** A plan aimed at devices by customer, as a schedule's device criteria are declared. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(field = "target.organizationIds", many = true, fillEmptyWithScope = true)
    @org.springframework.data.mongodb.core.mapping.Document("scope_plans")
    static class Plan implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private Target target;
    }

    /** The customers a plan aims at; none means all devices. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static class Target {
        private List<String> organizationIds;
    }

    /** Mirrors ToolApprovalRequest's declaration in saas-lib: the requester is the owner of an unlinked approval. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(ownerField = "requestedBy")
    @org.springframework.data.mongodb.core.mapping.Document("scope_approvals")
    static class Approval implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
        private String requestedBy;
    }

    /** Mirrors ChatAttachment's declaration in saas-lib: the uploader is the owner of an unlinked attachment. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(ownerField = "uploadedBy")
    @org.springframework.data.mongodb.core.mapping.Document("scope_attachments")
    static class Attachment implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
        private String uploadedBy;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static class Owner {
        private String organizationId;
    }
}
