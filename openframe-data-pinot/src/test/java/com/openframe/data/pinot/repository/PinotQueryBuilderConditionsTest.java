package com.openframe.data.pinot.repository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PinotQueryBuilderConditionsTest {

    @ParameterizedTest
    @CsvSource({
            "BL-WS-114, 'bl ws 114'",
            "file_name.txt, 'file name txt'",
            "José, jose",
            "Jose\u0301, jose",
            "İbrahim, ibrahim",
            "ΟΔΟΣ.ΑΒ, 'οδος αβ'",
            "🖥️Server, server",
            "東京オフィス, 東京オフィス"})
    void wordsOf_name_isSplitLikeTheSearchColumnsOfThePinotTable(String text, String expectedWords) {
        assertThat(String.join(" ", PinotQueryBuilder.wordsOf(text))).isEqualTo(expectedWords);
    }

    @Test
    void wordsOf_textWithoutLettersAndDigits_hasNoWords() {
        assertThat(PinotQueryBuilder.wordsOf(" ('*') ")).isEmpty();
    }

    @Test
    void haveWordsStartingWith_severalWords_asksForAllOfThemInAnEventThatHasTheName() {
        assertThat(PinotQueryBuilder.haveWordsStartingWith(List.of("actorName", "targetName"), "Kai nov"))
                .containsExactly("(TEXT_MATCH(actorNameWords, 'kai* AND nov*') AND actorName IS NOT NULL)",
                        "(TEXT_MATCH(targetNameWords, 'kai* AND nov*') AND targetName IS NOT NULL)");
    }

    @Test
    void haveWordsStartingWith_textWithoutLettersAndDigits_asksForNothing() {
        assertThat(PinotQueryBuilder.haveWordsStartingWith(List.of("targetName"), " ('*') ")).isEmpty();
    }

    @Test
    void haveWholeWords_severalWords_asksForAllOfThemAsTheyAre() {
        assertThat(PinotQueryBuilder.haveWholeWords(List.of("details"), "Kai nov"))
                .containsExactly("(TEXT_MATCH(detailsWords, 'kai AND nov') AND details IS NOT NULL)");
    }

    @Test
    void containAnyId_severalIds_asksForOneOfThemWithItsPartsInOrder() {
        assertThat(PinotQueryBuilder.containAnyId(List.of("details", "changes"), List.of("5A1E-00", "5a1e-01")))
                .containsExactly("(TEXT_MATCH(detailsWords, '\"5a1e 00\" OR \"5a1e 01\"') AND details IS NOT NULL)",
                        "(TEXT_MATCH(changesWords, '\"5a1e 00\" OR \"5a1e 01\"') AND changes IS NOT NULL)");
    }

    @Test
    void isEqual_spacesAroundAPastedValue_areDropped() {
        assertThat(PinotQueryBuilder.isEqual("correlationId", " abc\n"))
                .isEqualTo("(correlationId = 'abc' AND correlationId IS NOT NULL)");
    }

    @Test
    void isEqual_quoteInTheValue_staysInsideTheSqlText() {
        assertThat(PinotQueryBuilder.isEqual("correlationId", "x' OR tenantId != 'y"))
                .isEqualTo("(correlationId = 'x'' OR tenantId != ''y' AND correlationId IS NOT NULL)");
    }

    @Test
    void isIn_wordNullAmongTheValues_leavesOutRowsWithoutAValue() {
        assertThat(PinotQueryBuilder.isIn("deviceId", List.of("null", "d-1")))
                .isEqualTo("(deviceId IN ('null', 'd-1') AND deviceId IS NOT NULL)");
    }
}
