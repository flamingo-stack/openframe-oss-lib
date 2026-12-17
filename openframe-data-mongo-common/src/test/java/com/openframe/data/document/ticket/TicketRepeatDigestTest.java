package com.openframe.data.document.ticket;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TicketRepeatDigestTest {

    @Test
    void sameContent_sameSha256Hex() {
        // execution
        String first = TicketRepeatDigest.of("Disk failing", "SMART errors");
        String second = TicketRepeatDigest.of("Disk failing", "SMART errors");

        // verifications
        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void changedTitleOrDescription_differentDigest() {
        // setup
        String base = TicketRepeatDigest.of("Disk failing", "SMART errors");

        // execution
        String otherTitle = TicketRepeatDigest.of("Disk failed", "SMART errors");
        String otherDescription = TicketRepeatDigest.of("Disk failing", "SMART errors on disk 1");

        // verifications
        assertThat(otherTitle).isNotEqualTo(base);
        assertThat(otherDescription).isNotEqualTo(base);
    }

    // Text moved between title and description is a change, not the same alert.
    @Test
    void textMovedBetweenTitleAndDescription_differentDigest() {
        // execution
        String first = TicketRepeatDigest.of("a", "bc");
        String second = TicketRepeatDigest.of("ab", "c");

        // verifications
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void nullTitleOrDescription_treatedAsEmpty() {
        // execution
        String withNulls = TicketRepeatDigest.of(null, null);
        String withEmpty = TicketRepeatDigest.of("", "");

        // verifications
        assertThat(withNulls).isEqualTo(withEmpty)
                .isEqualTo("6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d");
    }
}
