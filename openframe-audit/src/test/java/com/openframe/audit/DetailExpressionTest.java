package com.openframe.audit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DetailExpressionTest {

    @Test
    void parse_spacesAroundSeparator_trimsKeyAndExpression() {
        // setup
        String entry = " tagId = #tagId ";

        // execution
        DetailExpression detail = DetailExpression.parse(entry);

        // verifications
        assertThat(detail).isEqualTo(new DetailExpression("tagId", "#tagId"));
    }
}
