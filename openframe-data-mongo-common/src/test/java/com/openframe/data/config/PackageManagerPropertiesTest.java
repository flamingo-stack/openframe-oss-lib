package com.openframe.data.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PackageManagerPropertiesTest {

    private static final String FEED_URL = "https://feed.openframe.build/choco/index.json";

    private PackageManagerProperties properties;

    @BeforeEach
    void setUp() {
        properties = new PackageManagerProperties();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void validate_chocoEnabledBlankFeedUrl_throwsIllegalState(String feedUrl) {
        // setup
        properties.setChocoEnabled(true);
        properties.getChoco().setFeedUrl(feedUrl);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, properties::validate);

        // verifications
        assertThat(ex.getMessage()).containsIgnoringCase("choco").contains("feed-url");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://feed/choco/index.json", "https://feed/choco/", "https://feed/choco/v3.json"})
    void validate_chocoEnabledFeedUrlNotAnHttpsIndexJson_throwsIllegalState(String feedUrl) {
        // setup
        properties.setChocoEnabled(true);
        properties.getChoco().setFeedUrl(feedUrl);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, properties::validate);

        // verifications
        assertThat(ex.getMessage()).containsIgnoringCase("choco").contains("feed-url");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://feed/choco/index.json", "https://feed/choco/", "https://feed/choco/v3.json"})
    void validate_chocoDisabledFeedUrlNotAnHttpsIndexJson_passes(String feedUrl) {
        // setup
        properties.setChocoEnabled(false);
        properties.getChoco().setFeedUrl(feedUrl);

        // execution
        Throwable thrown = catchThrowable(properties::validate);

        // verifications
        assertThat(thrown).isNull();
    }

    @Test
    void validate_chocoEnabledHttpsIndexJsonFeedUrl_passes() {
        // setup
        properties.setChocoEnabled(true);
        properties.getChoco().setFeedUrl(FEED_URL);

        // execution
        Throwable thrown = catchThrowable(properties::validate);

        // verifications
        assertThat(thrown).isNull();
    }

    @Test
    void validate_chocoDisabledBlankFeedUrl_passes() {
        // setup
        properties.setChocoEnabled(false);
        properties.getChoco().setFeedUrl(" ");

        // execution
        Throwable thrown = catchThrowable(properties::validate);

        // verifications
        assertThat(thrown).isNull();
    }

    @Test
    void validate_defaultsWithChocoDisabled_passes() {
        // execution
        Throwable thrown = catchThrowable(properties::validate);

        // verifications
        assertThat(thrown).isNull();
    }

    @Test
    void getChoco_defaults_noFeedUrl() {
        // execution
        PackageManagerProperties.Choco choco = properties.getChoco();

        // verifications
        assertThat(choco.getFeedUrl()).isNull();
    }

    @Test
    void feedDirectory_feedIndexUrl_directoryWithoutTrailingSlash() {
        // setup
        properties.getChoco().setFeedUrl(FEED_URL);

        // execution
        String directory = properties.getChoco().feedDirectory();

        // verifications
        assertThat(directory).isEqualTo("https://feed.openframe.build/choco");
    }
}
