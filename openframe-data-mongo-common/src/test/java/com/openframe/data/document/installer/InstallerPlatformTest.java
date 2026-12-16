package com.openframe.data.document.installer;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerPlatformTest {

    @ParameterizedTest
    @CsvSource({
            "windows, WINDOWS",
            "macos, MACOS"
    })
    void parse_knownValue_returnsItsPlatform(String value, InstallerPlatform expected) {
        // setup

        // execution
        Optional<InstallerPlatform> platform = InstallerPlatform.parse(value);

        // verifications
        assertThat(platform).contains(expected);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "linux", "Windows", "WINDOWS", "windows ", "windows,macos"})
    void parse_anyOtherValue_returnsEmpty(String value) {
        // setup

        // execution
        Optional<InstallerPlatform> platform = InstallerPlatform.parse(value);

        // verifications
        assertThat(platform).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "WINDOWS, windows, .exe",
            "MACOS, macos, .pkg"
    })
    void platform_valueAndFileExtension_matchTheInstallerContract(InstallerPlatform platform, String value, String extension) {
        // setup

        // execution
        // verifications
        assertThat(platform)
                .extracting(InstallerPlatform::value, InstallerPlatform::fileExtension)
                .containsExactly(value, extension);
    }
}
