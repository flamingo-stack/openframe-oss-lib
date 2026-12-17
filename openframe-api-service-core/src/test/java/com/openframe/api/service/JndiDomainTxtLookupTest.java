package com.openframe.api.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class JndiDomainTxtLookupTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\'', value = {
            "token-1|token-1",
            "'\"token-1\"'|token-1",
            "'\"token\" \"-1\"'|token-1",
            "'  \"token-1\" '|token-1"
    })
    void unquoted_dropsQuotesAndJoinsPieces(String value, String expected) {
        assertThat(JndiDomainTxtLookup.unquoted(value)).isEqualTo(expected);
    }
}
