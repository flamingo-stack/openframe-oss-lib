package com.openframe.audit;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditFactsTest {

    @Test
    void capture_restoresTheOuterScopeAfterANestedFailure() throws Throwable {
        AuditFacts facts = new AuditFacts();
        List<OfferFact> offers = new ArrayList<>();
        List<ArchiveFact> archives = new ArrayList<>();
        var first = new OfferFact("first");
        var archived = new ArchiveFact("archived");
        var last = new OfferFact("last");

        String result = facts.capture(OfferFact.class, offers::add, () -> {
            facts.remember(first);
            assertThatThrownBy(() -> facts.capture(ArchiveFact.class, archives::add, () -> {
                facts.remember(archived);
                facts.remember(new OfferFact("inner"));
                throw new IllegalStateException("failed");
            })).isInstanceOf(IllegalStateException.class);
            facts.remember(last);
            return "business result";
        });
        facts.remember(new OfferFact("outside"));

        assertThat(result).isEqualTo("business result");
        assertThat(offers).containsExactly(first, last);
        assertThat(archives).containsExactly(archived);
    }

    private record OfferFact(String id) implements AuditFacts.Fact {}

    private record ArchiveFact(String id) implements AuditFacts.Fact {}
}
