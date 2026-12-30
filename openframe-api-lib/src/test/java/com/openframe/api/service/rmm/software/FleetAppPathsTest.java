package com.openframe.api.service.rmm.software;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class FleetAppPathsTest {

    private static Stream<Arguments> userApplicationsCopies() {
        return Stream.of(
                Arguments.of(List.of(), false),
                Arguments.of(List.of("/Users/alice/Applications/Slack.app"), true),
                Arguments.of(List.of("/Users/alice/Applications/Slack.app",
                        "/Users/alice/Applications/Slack.app/Contents/Helpers/Slack Helper.app"), true),
                Arguments.of(List.of("/Applications/Slack.app"), false),
                Arguments.of(List.of("/Applications/Slack.app", "/Users/alice/Applications/Slack.app"), false),
                Arguments.of(List.of("/Users/alice/Applications/Chrome Apps.localized/Gmail.app"), false));
    }

    @ParameterizedTest
    @MethodSource("userApplicationsCopies")
    void userApplicationsOnly_installedPaths_trueOnlyWhenEveryTopLevelCopyIsInAUsersFolder(
            List<String> installedPaths, boolean expected) {
        // execution
        boolean result = FleetAppPaths.userApplicationsOnly(installedPaths);

        // verifications
        assertThat(result).isEqualTo(expected);
    }
}
