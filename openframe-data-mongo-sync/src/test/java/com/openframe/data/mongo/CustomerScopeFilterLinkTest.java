package com.openframe.data.mongo;

import com.openframe.data.document.CustomerScoped;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link CustomerScopeFilter} for a rule that lets records in through a link key ({@link CustomerScoped#linkField()}). */
class CustomerScopeFilterLinkTest {

    private static final String A = "org-a";
    private static final String CONN_A = "conn-a";
    private static final String CONN_B = "conn-b";

    @CustomerScoped(linkField = "connectionId", linkCollection = "links")
    private static final class Linked {
    }

    @CustomerScoped
    private static final class Plain {
    }

    @CustomerScoped(field = "organizationIds", many = true, linkField = "connectionId", linkCollection = "links")
    private static final class ManyWithLink {
    }

    private static CustomerScoped ruleOf(Class<?> type) {
        return type.getAnnotation(CustomerScoped.class);
    }

    private static CustomerScopeFilter linked(Supplier<Set<String>> keys) {
        return new CustomerScopeFilter(ruleOf(Linked.class), Set.of(A), null, keys);
    }

    @Test
    @DisplayName("Given a rule with a link field, when its criteria are built, then the own customer or a linked key lets a record in")
    void criteria_ownCustomerOrLinkedKey() {
        CustomerScopeFilter filter = linked(() -> Set.of(CONN_B, CONN_A));

        Document expected = new Document("$or", List.of(
                new Document("organizationId", new Document("$in", List.of(A))),
                new Document("connectionId", new Document("$in", List.of(CONN_A, CONN_B)))));
        assertThat(filter.criteria()).isEqualTo(expected);
        assertThat(filter.writeCriteria()).isEqualTo(expected);
    }

    @Test
    @DisplayName("Given a rule without a link field, when its criteria are built, then they are the own customer's alone and no link is read")
    void criteria_withoutLink_unchanged() {
        AtomicInteger reads = new AtomicInteger();
        CustomerScopeFilter filter = new CustomerScopeFilter(ruleOf(Plain.class), Set.of(A), null, () -> {
            reads.incrementAndGet();
            return Set.of(CONN_A);
        });

        assertThat(filter.hasLink()).isFalse();
        assertThat(filter.criteria()).isEqualTo(new Document("organizationId", new Document("$in", List.of(A))));
        assertThat(filter.allows(new Document("connectionId", CONN_A))).isFalse();
        assertThat(reads).hasValue(0);
    }

    @Test
    @DisplayName("Given a list-of-customers rule that names a link field, when it is used, then the link is ignored")
    void manyRule_ignoresLink() {
        CustomerScopeFilter filter = new CustomerScopeFilter(ruleOf(ManyWithLink.class), Set.of(A), null,
                () -> Set.of(CONN_A));

        assertThat(filter.hasLink()).isFalse();
        assertThat(filter.allows(new Document("connectionId", CONN_A))).isFalse();
    }

    @Test
    @DisplayName("Given a filter whose criteria are built twice and a record checked, when the link is read, then it is read once")
    void linkedKeys_readOnce() {
        AtomicInteger reads = new AtomicInteger();
        CustomerScopeFilter filter = linked(() -> {
            reads.incrementAndGet();
            return Set.of(CONN_A);
        });

        filter.criteria();
        filter.criteria();
        filter.allows(new Document("connectionId", CONN_A));

        assertThat(reads).hasValue(1);
    }

    @Test
    @DisplayName("Given a lookup that answers null, when the filter is used, then no key lets a record in")
    void linkedKeys_nullIsNone() {
        CustomerScopeFilter filter = linked(() -> null);

        assertThat(filter.allows(new Document("connectionId", CONN_A))).isFalse();
        assertThat(filter.allows(new Document("organizationId", A))).isTrue();
    }

    @Test
    @DisplayName("Given a record to write, when it is checked, then every customer it names, by key or its own, must be inside")
    void allows_everyNamedCustomerInside() {
        CustomerScopeFilter filter = linked(() -> Set.of(CONN_A));

        assertThat(filter.allows(new Document("connectionId", CONN_A))).isTrue();
        assertThat(filter.allows(new Document("organizationId", A))).isTrue();
        assertThat(filter.allows(new Document("organizationId", A).append("connectionId", CONN_A))).isTrue();
        assertThat(filter.allows(new Document("organizationId", A).append("connectionId", CONN_B))).isFalse();
        assertThat(filter.allows(new Document("organizationId", "org-b").append("connectionId", CONN_A))).isFalse();
        assertThat(filter.allows(new Document("connectionId", CONN_B))).isFalse();
        assertThat(filter.allows(new Document("connectionId", null))).isFalse();
        assertThat(filter.allows(new Document())).isFalse();
    }

    @Test
    @DisplayName("Given updates of the link field, when they are checked, then only a move to a linked key passes")
    void allowsUpdate_linkFieldMoves() {
        CustomerScopeFilter filter = linked(() -> Set.of(CONN_A));

        assertThat(filter.allowsUpdate(new Document("$set", new Document("connectionId", CONN_A)))).isTrue();
        assertThat(filter.allowsUpdate(new Document("$set", new Document("name", "x")))).isTrue();
        assertThat(filter.allowsUpdate(new Document("$set", new Document("connectionId", CONN_B)))).isFalse();
        assertThat(filter.allowsUpdate(new Document("$set", new Document("connectionId", null)))).isFalse();
        assertThat(filter.allowsUpdate(new Document("$unset", new Document("connectionId", "")))).isFalse();
        assertThat(filter.allowsUpdate(new Document("$rename", new Document("connectionId", "c")))).isFalse();
        assertThat(filter.allowsUpdate(new Document("", List.of(
                new Document("$set", new Document("connectionId", CONN_A)))))).isFalse();
        assertThat(filter.allowsUpdate(new Document("", List.of(new Document("$unset", "connectionId"))))).isFalse();
    }

    @Test
    @DisplayName("Given upserts, when the record they would insert is read, then the link key named by the update or the query is in it")
    void insertedAndQueriedRecord_carryTheKey() {
        CustomerScopeFilter filter = linked(() -> Set.of(CONN_A));

        Document byUpdate = filter.insertedRecord(new Document("name", "x"),
                new Document("$set", new Document("connectionId", CONN_A)));
        Document byQuery = filter.insertedRecord(new Document("connectionId", CONN_B),
                new Document("$set", new Document("name", "x")));
        Document both = filter.queriedRecord(new Document("$and", List.of(
                new Document("organizationId", A), new Document("connectionId", Map.of("$eq", CONN_B)))));

        assertThat(byUpdate).isEqualTo(new Document("connectionId", CONN_A));
        assertThat(filter.allows(byUpdate)).isTrue();
        assertThat(byQuery).isEqualTo(new Document("connectionId", CONN_B));
        assertThat(filter.allows(byQuery)).isFalse();
        assertThat(both).isEqualTo(new Document("organizationId", A).append("connectionId", CONN_B));
        assertThat(filter.allows(both)).isFalse();
        assertThat(filter.queriedRecord(new Document("name", "x"))).isNull();
        assertThat(filter.insertedRecord(new Document("name", "x"), new Document("$set", new Document("n", 1))))
                .isNull();
    }
}
