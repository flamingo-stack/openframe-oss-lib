package com.openframe.core.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class SoftwareVersionsTest {

    @ParameterizedTest
    @CsvSource({"9.0,10.0", "1.2,1.2.1", "2.53.0,2.56.0_2", "1.2.2,1.2.3-beta", "1.0,20240101123456.0", "2.56.0_1,2.56.0_2"})
    void lowerComesFirst(String lower, String higher) {
        assertThat(SoftwareVersions.compare(lower, higher)).isNegative();
        assertThat(SoftwareVersions.compare(higher, lower)).isPositive();
    }

    @Test
    void sameVersion_isEqual() {
        assertThat(SoftwareVersions.compare("1.2.3", "1.2.3")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"9.0,10.0", "1.2,1.2.1", "0.1.9,0.2", "1.0,1.0.1"})
    void compareBySegments_aNumberIsLower_lowerComesFirst(String lower, String higher) {
        // setup

        // execution
        int lowerFirst = SoftwareVersions.compareBySegments(lower, higher);
        int higherFirst = SoftwareVersions.compareBySegments(higher, lower);

        // verifications
        assertThat(lowerFirst).isNegative();
        assertThat(higherFirst).isPositive();
    }

    @ParameterizedTest
    @CsvSource({"1.0,1.0.0", "1,1.0.0", "2.56.0_1,2.56.0_2", "1.2.3,1.2.3-beta", "1.2.3,1.2.3"})
    void compareBySegments_sameNumbersWrittenDifferently_equal(String one, String other) {
        // setup

        // execution
        int forward = SoftwareVersions.compareBySegments(one, other);
        int backward = SoftwareVersions.compareBySegments(other, one);

        // verifications
        assertThat(forward).isZero();
        assertThat(backward).isZero();
    }
}
