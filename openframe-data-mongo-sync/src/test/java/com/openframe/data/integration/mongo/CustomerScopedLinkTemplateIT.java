package com.openframe.data.integration.mongo;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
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
 * The customer filter of {@link TenantAwareMongoTemplate} for a collection whose records reach their customers through
 * a link collection ({@link CustomerScoped#linkField()}), against a real Mongo: a synced directory row is inside a
 * caller's scope when one of its connection's link records belongs to one of their customers, and a row of its own
 * (an OpenFrame account) when its own customer does. Mirrors how saas-lib declares the synced directory collections
 * against {@code directory_connection_links}.
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomerScopedLinkTemplateIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final String OTHER_TENANT = "tenant-2";
    private static final String A = "org-a";
    private static final String B = "org-b";

    /** A connection linked to A only. */
    private static final String CONN_A = "conn-a";

    /** A connection linked to A and B. */
    private static final String CONN_AB = "conn-ab";

    /** A connection linked to B only. */
    private static final String CONN_B = "conn-b";

    /** A connection with no link at all. */
    private static final String CONN_UNLINKED = "conn-unlinked";

    /** A connection linked to A, but in another tenant's link record. */
    private static final String CONN_OTHER_TENANT = "conn-other-tenant";

    /** The restriction the provider answers with; empty for a caller with every customer. */
    private static final AtomicReference<Optional<Set<String>>> RESTRICTION = new AtomicReference<>(Optional.empty());

    private static final CustomerScopeProvider PROVIDER = new CustomerScopeProvider() {
        @Override
        public Optional<Set<String>> restriction() {
            return RESTRICTION.get();
        }

        @Override
        public RuntimeException outsideScope(String collection) {
            return new IllegalStateException("outside scope: " + collection);
        }
    };

    private static MongoClient client;
    private static MongoTemplate raw;
    private static TenantAwareMongoTemplate template;

    /** A template with no provider, as in {@code off} and {@code shadow}, where no provider bean exists. */
    private static TenantAwareMongoTemplate withoutProvider;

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
        MongoDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, "customer-scope-link");
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext context = new MongoMappingContext();
        context.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        context.setInitialEntitySet(Set.of(Link.class, SyncedRow.class, SyncedGroup.class, MisLinkedRow.class,
                TransientRow.class));
        context.afterPropertiesSet();
        MappingMongoConverter converter = new MappingMongoConverter(new DefaultDbRefResolver(factory), context);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        raw = new MongoTemplate(factory, converter);
        template = new TenantAwareMongoTemplate(factory, converter, () -> TENANT);
        template.setCustomerScopeProvider(() -> PROVIDER);
        withoutProvider = new TenantAwareMongoTemplate(factory, converter, () -> TENANT);
        withoutProvider.setCustomerScopeProvider(() -> null);
    }

    @AfterAll
    static void tearDown() {
        client.close();
    }

    @BeforeEach
    void seed() {
        RESTRICTION.set(Optional.empty());
        raw.remove(new Query(), Link.class);
        raw.remove(new Query(), SyncedRow.class);
        raw.remove(new Query(), SyncedGroup.class);
        raw.remove(new Query(), MisLinkedRow.class);
        raw.remove(new Query(), TransientRow.class);
        raw.remove(new Query(), "scope_plain_links");
        raw.insert(new Link("l-a", TENANT, CONN_A, A));
        raw.insert(new Link("l-ab-a", TENANT, CONN_AB, A));
        raw.insert(new Link("l-ab-b", TENANT, CONN_AB, B));
        raw.insert(new Link("l-b", TENANT, CONN_B, B));
        raw.insert(new Link("l-other-tenant", OTHER_TENANT, CONN_OTHER_TENANT, A));
        raw.insert(new SyncedRow("r-a", TENANT, null, CONN_A, "alpha"));
        raw.insert(new SyncedRow("r-ab", TENANT, null, CONN_AB, "alpha"));
        raw.insert(new SyncedRow("r-b", TENANT, null, CONN_B, "alpha"));
        raw.insert(new SyncedRow("r-unlinked", TENANT, null, CONN_UNLINKED, "alpha"));
        raw.insert(new SyncedRow("r-other-tenant", TENANT, null, CONN_OTHER_TENANT, "alpha"));
        raw.insert(new SyncedRow("r-own-a", TENANT, A, null, "alpha"));
        raw.insert(new SyncedRow("r-own-b", TENANT, B, null, "alpha"));
        raw.insert(new SyncedGroup("g-a", TENANT, CONN_A));
        raw.insert(new SyncedGroup("g-b", TENANT, CONN_B));
        raw.insert(new SyncedGroup("g-unlinked", TENANT, CONN_UNLINKED));
    }

    private static void limitTo(String... organizationIds) {
        RESTRICTION.set(Optional.of(Set.of(organizationIds)));
    }

    private static List<String> ids(List<? extends HasId> records) {
        return records.stream().map(HasId::getId).sorted().toList();
    }

    private static List<String> allRowIds() {
        return ids(raw.findAll(SyncedRow.class));
    }

    @Test
    @DisplayName("Given a caller with every customer, when synced rows are read, then every row comes back, linked or not")
    void unrestricted_readsEverything() {
        assertThat(ids(template.findAll(SyncedRow.class))).isEqualTo(allRowIds());
        assertThat(template.count(new Query(), SyncedRow.class)).isEqualTo(7);
        assertThat(ids(template.findAll(SyncedGroup.class))).containsExactly("g-a", "g-b", "g-unlinked");
    }

    @Test
    @DisplayName("Given no provider (off and shadow), when synced rows are read and written, then everything runs as before")
    void noProvider_runsAsBefore() {
        assertThat(ids(withoutProvider.findAll(SyncedRow.class))).isEqualTo(allRowIds());
        assertThat(withoutProvider.findById("r-b", SyncedRow.class)).isNotNull();
        withoutProvider.updateFirst(Query.query(Criteria.where("_id").is("r-b")),
                Update.update("connectionId", CONN_UNLINKED), SyncedRow.class);
        withoutProvider.save(new SyncedRow("r-new", TENANT, null, CONN_UNLINKED, "new"));

        assertThat(raw.findById("r-b", SyncedRow.class).getConnectionId()).isEqualTo(CONN_UNLINKED);
        assertThat(raw.findById("r-new", SyncedRow.class)).isNotNull();
    }

    @Test
    @DisplayName("Given a caller limited to A, when synced rows are listed, counted, read by id or checked, then only rows of connections linked to A and A's own rows come back")
    void limitedToA_readsLinkedAndOwnRows() {
        limitTo(A);

        assertThat(ids(template.find(new Query(), SyncedRow.class))).containsExactly("r-a", "r-ab", "r-own-a");
        assertThat(ids(template.findAll(SyncedRow.class))).containsExactly("r-a", "r-ab", "r-own-a");
        assertThat(template.count(new Query(), SyncedRow.class)).isEqualTo(3);
        assertThat(template.count(new Query(), "scope_synced_rows")).isEqualTo(3);
        assertThat(template.findById("r-a", SyncedRow.class)).isNotNull();
        assertThat(template.findById("r-b", SyncedRow.class)).isNull();
        assertThat(template.findById("r-unlinked", SyncedRow.class)).isNull();
        assertThat(template.exists(Query.query(Criteria.where("_id").is("r-own-b")), SyncedRow.class)).isFalse();
        assertThat(template.findDistinct(new Query(), "connectionId", SyncedRow.class, String.class))
                .containsExactlyInAnyOrder(CONN_A, CONN_AB);
    }

    @Test
    @DisplayName("Given a caller limited to B, when synced rows are read, then a connection linked to A and B is in, A's only connection is out")
    void limitedToB_sharedConnectionIsIn() {
        limitTo(B);

        assertThat(ids(template.findAll(SyncedRow.class))).containsExactly("r-ab", "r-b", "r-own-b");
        assertThat(ids(template.findAll(SyncedGroup.class))).containsExactly("g-b");
    }

    @Test
    @DisplayName("Given a caller limited to A, when a collection with no stored customer field is read, then only groups of connections linked to A come back")
    void limitedToA_groupsWithoutOwnCustomer() {
        limitTo(A);

        assertThat(ids(template.findAll(SyncedGroup.class))).containsExactly("g-a");
        assertThat(template.findById("g-unlinked", SyncedGroup.class)).isNull();
    }

    @Test
    @DisplayName("Given a connection with no link, or linked only in another tenant, when a caller limited to A reads, then its rows stay out")
    void unlinkedAndOtherTenantConnections_stayOut() {
        limitTo(A);

        assertThat(template.find(Query.query(Criteria.where("connectionId").is(CONN_UNLINKED)), SyncedRow.class))
                .isEmpty();
        assertThat(template.find(Query.query(Criteria.where("connectionId").is(CONN_OTHER_TENANT)), SyncedRow.class))
                .isEmpty();
    }

    @Test
    @DisplayName("Given a caller limited to no customer at all, when synced rows are read, then nothing comes back")
    void limitedToNothing_readsNothing() {
        RESTRICTION.set(Optional.of(Set.of()));

        assertThat(template.findAll(SyncedRow.class)).isEmpty();
        assertThat(template.count(new Query(), SyncedGroup.class)).isZero();
    }

    @Test
    @DisplayName("Given a caller limited to A, when a fluent query or an aggregation runs, then only A's rows are seen")
    void limitedToA_fluentAndAggregation() {
        limitTo(A);

        List<SyncedRow> fluent = template.query(SyncedRow.class)
                .matching(Query.query(Criteria.where("name").is("alpha"))).all();
        List<Document> perConnection = template.aggregate(
                Aggregation.newAggregation(SyncedRow.class, Aggregation.group("connectionId").count().as("n")),
                Document.class).getMappedResults();

        assertThat(ids(fluent)).containsExactly("r-a", "r-ab", "r-own-a");
        assertThat(perConnection).extracting(row -> row.get("_id"))
                .containsExactlyInAnyOrder(CONN_A, CONN_AB, null);
    }

    @Test
    @DisplayName("Given a caller limited to A, when every row is updated or removed, then only rows inside A change")
    void limitedToA_updatesAndDeletesStayInside() {
        limitTo(A);

        template.updateMulti(new Query(), Update.update("name", "renamed"), SyncedRow.class);
        template.remove(Query.query(Criteria.where("_id").in("r-ab", "r-b", "r-unlinked")), SyncedRow.class);

        RESTRICTION.set(Optional.empty());
        assertThat(raw.findById("r-a", SyncedRow.class).getName()).isEqualTo("renamed");
        assertThat(raw.findById("r-own-a", SyncedRow.class).getName()).isEqualTo("renamed");
        assertThat(raw.findById("r-b", SyncedRow.class).getName()).isEqualTo("alpha");
        assertThat(raw.findById("r-own-b", SyncedRow.class).getName()).isEqualTo("alpha");
        assertThat(raw.findById("r-ab", SyncedRow.class)).isNull();
        assertThat(raw.findById("r-b", SyncedRow.class)).isNotNull();
        assertThat(raw.findById("r-unlinked", SyncedRow.class)).isNotNull();
    }

    @Test
    @DisplayName("Given a caller limited to A, when an update moves a row's connection, then only a move to another connection inside A passes")
    void limitedToA_connectionMovesStayInside() {
        limitTo(A);
        Query rowA = Query.query(Criteria.where("_id").is("r-a"));

        assertThatThrownBy(() -> template.updateFirst(rowA, Update.update("connectionId", CONN_B), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.updateFirst(rowA, new Update().unset("connectionId"), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.updateFirst(rowA, Update.update("connectionId", null), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        template.updateFirst(rowA, Update.update("connectionId", CONN_AB), SyncedRow.class);

        assertThat(raw.findById("r-a", SyncedRow.class).getConnectionId()).isEqualTo(CONN_AB);
    }

    @Test
    @DisplayName("Given a caller limited to A, when synced rows are saved or inserted, then only rows of a connection inside A, or of A itself, are written")
    void limitedToA_writesNeedAConnectionInside() {
        limitTo(A);

        assertThatThrownBy(() -> template.save(new SyncedRow("r-new", TENANT, null, CONN_B, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.insert(new SyncedRow("r-new", TENANT, null, CONN_UNLINKED, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.save(new SyncedRow("r-b", TENANT, null, CONN_A, "taken")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.insert(new SyncedGroup("g-new", TENANT, CONN_B)))
                .isInstanceOf(IllegalStateException.class);

        template.save(new SyncedRow("r-new-a", TENANT, null, CONN_A, "x"));
        template.save(new SyncedRow("r-new-ab", TENANT, null, CONN_AB, "x"));
        template.insert(new SyncedRow("r-new-own", TENANT, A, null, "x"));
        template.save(new SyncedRow("r-a", TENANT, null, CONN_A, "saved"));
        template.insert(new SyncedGroup("g-new", TENANT, CONN_A));

        assertThat(raw.findById("r-new-a", SyncedRow.class)).isNotNull();
        assertThat(raw.findById("r-new-ab", SyncedRow.class)).isNotNull();
        assertThat(raw.findById("r-new-own", SyncedRow.class)).isNotNull();
        assertThat(raw.findById("r-a", SyncedRow.class).getName()).isEqualTo("saved");
        assertThat(raw.findById("g-new", SyncedGroup.class)).isNotNull();
    }

    @Test
    @DisplayName("Given a caller limited to A, when a row of A's own is written with a connection outside A, then it is refused, so nothing is planted into B's scope")
    void limitedToA_ownRowCannotCarryAnOutsideConnection() {
        limitTo(A);

        assertThatThrownBy(() -> template.save(new SyncedRow("r-plant", TENANT, A, CONN_B, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.insert(new SyncedRow("r-plant", TENANT, A, CONN_UNLINKED, "x")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.save(new SyncedRow("r-own-a", TENANT, A, CONN_B, "moved")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.upsert(
                Query.query(Criteria.where("organizationId").is(A).and("connectionId").is(CONN_B)),
                Update.update("name", "planted"), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.save(new SyncedRow("r-a", TENANT, B, CONN_A, "x")))
                .isInstanceOf(IllegalStateException.class);
        template.save(new SyncedRow("r-both-a", TENANT, A, CONN_AB, "x"));

        RESTRICTION.set(Optional.empty());
        assertThat(raw.findById("r-plant", SyncedRow.class)).isNull();
        assertThat(raw.findById("r-own-a", SyncedRow.class).getConnectionId()).isNull();
        assertThat(raw.findById("r-both-a", SyncedRow.class)).isNotNull();
    }

    @Test
    @DisplayName("Given an entity whose customer field is never stored, when a caller limited to A saves it with another customer filled in, then only its connection decides")
    void transientCustomerField_isNotTakenForTheRecordsCustomer() {
        raw.insert(new TransientRow("t-ab", TENANT, null, CONN_AB));
        limitTo(A);

        TransientRow row = template.findById("t-ab", TransientRow.class);
        row.setOrganizationId(B);
        template.save(row);
        assertThatThrownBy(() -> template.save(new TransientRow("t-b", TENANT, A, CONN_B)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Given a caller limited to A, when an upsert names a connection, then one inside A upserts and one outside is refused")
    void limitedToA_upsertsByConnection() {
        limitTo(A);

        assertThatThrownBy(() -> template.upsert(
                Query.query(Criteria.where("connectionId").is(CONN_B).and("name").is("fresh")),
                Update.update("name", "fresh"), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> template.upsert(Query.query(Criteria.where("name").is("fresh")),
                new Update().set("connectionId", CONN_UNLINKED), SyncedRow.class))
                .isInstanceOf(IllegalStateException.class);
        template.upsert(Query.query(Criteria.where("connectionId").is(CONN_A).and("name").is("fresh")),
                Update.update("name", "fresh"), SyncedRow.class);
        template.upsert(Query.query(Criteria.where("name").is("fresher")),
                new Update().set("connectionId", CONN_AB), SyncedRow.class);

        RESTRICTION.set(Optional.empty());
        assertThat(raw.find(Query.query(Criteria.where("name").is("fresh")), SyncedRow.class))
                .extracting(SyncedRow::getConnectionId).containsExactly(CONN_A);
        assertThat(raw.find(Query.query(Criteria.where("name").is("fresher")), SyncedRow.class))
                .extracting(SyncedRow::getConnectionId).containsExactly(CONN_AB);
    }

    @Test
    @DisplayName("Given a caller limited to A, when a bulk update touches every row, then only rows inside A change")
    void limitedToA_bulkStaysInside() {
        limitTo(A);

        template.bulkOps(BulkOperations.BulkMode.ORDERED, SyncedRow.class)
                .updateMulti(new Query(), Update.update("name", "bulk"))
                .execute();

        RESTRICTION.set(Optional.empty());
        assertThat(raw.find(Query.query(Criteria.where("name").is("bulk")), SyncedRow.class))
                .extracting(SyncedRow::getId).containsExactlyInAnyOrder("r-a", "r-ab", "r-own-a");
    }

    @Test
    @DisplayName("Given a rule whose link collection is not customer-scoped, when a caller limited to A reads, then no row is let in through its keys")
    void linkCollectionNotScoped_failsClosed() {
        raw.insert(new Document("_id", "pl-a").append("tenantId", TENANT).append("connectionId", CONN_A)
                .append("organizationId", A), "scope_plain_links");
        raw.insert(new MisLinkedRow("m-a", TENANT, null, CONN_A));
        raw.insert(new MisLinkedRow("m-own-a", TENANT, A, null));
        limitTo(A);

        assertThat(ids(template.findAll(MisLinkedRow.class))).containsExactly("m-own-a");
        assertThatThrownBy(() -> template.insert(new MisLinkedRow("m-new", TENANT, null, CONN_A)))
                .isInstanceOf(IllegalStateException.class);
    }

    /** A record with an id, for the assertions. */
    interface HasId {
        String getId();
    }

    /** Mirrors {@code directory_connection_links}: one record per connection and customer. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped
    @org.springframework.data.mongodb.core.mapping.Document("scope_links")
    static class Link implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String connectionId;
        private String organizationId;
    }

    /** Mirrors {@code org_users}: a synced row names its connection, an OpenFrame row its own customer. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(linkField = "connectionId", linkCollection = "scope_links")
    @org.springframework.data.mongodb.core.mapping.Document("scope_synced_rows")
    static class SyncedRow implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
        private String connectionId;
        private String name;
    }

    /** A row whose link collection carries no customer scope: a misdeclaration that must let nothing in. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(linkField = "connectionId", linkCollection = "scope_plain_links")
    @org.springframework.data.mongodb.core.mapping.Document("scope_mislinked_rows")
    static class MisLinkedRow implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String organizationId;
        private String connectionId;
    }

    /** Mirrors the synced groups' declaration: a customer field filled at read time and never stored. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(linkField = "connectionId", linkCollection = "scope_links")
    @org.springframework.data.mongodb.core.mapping.Document("scope_transient_rows")
    static class TransientRow implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        @org.springframework.data.annotation.Transient
        private String organizationId;
        private String connectionId;
    }

    /** Mirrors the synced groups: no stored customer at all, only the connection. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @CustomerScoped(linkField = "connectionId", linkCollection = "scope_links")
    @org.springframework.data.mongodb.core.mapping.Document("scope_synced_groups")
    static class SyncedGroup implements TenantScoped, HasId {
        @Id
        private String id;
        private String tenantId;
        private String connectionId;
    }
}
