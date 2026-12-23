package com.openframe.core.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretKeyGeneratorTest {

    private final SecretKeyGenerator generator = new SecretKeyGenerator();

    @Test
    void generatesAlphanumericKeysOfFixedLength() {
        for (int i = 0; i < 10_000; i++) {
            String key = generator.generate();
            assertEquals(32, key.length());
            assertTrue(key.matches("[A-Za-z0-9]+"), "unexpected character in " + key);
        }
    }

    @Test
    void generatesDistinctKeys() {
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            keys.add(generator.generate());
        }
        assertEquals(1_000, keys.size());
    }

    @Test
    void hasKeyShape_generatedKey_true() {
        // setup
        String key = generator.generate();

        // execution
        boolean shaped = SecretKeyGenerator.hasKeyShape(key);

        // verifications
        assertThat(shaped).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Abcdefghijklmnopqrstuvwxyz01234", "Abcdefghijklmnopqrstuvwxyz0123456",
            "-bcdefghijklmnopqrstuvwxyz012345", "Abcdefghijklmnopqrstuvwxyz0123 5"})
    void hasKeyShape_notThirtyTwoLettersAndDigits_false(String value) {
        // setup

        // execution
        boolean shaped = SecretKeyGenerator.hasKeyShape(value);

        // verifications
        assertThat(shaped).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "seed-1, O0m1dinAyTfQYgxFQusiniG2E4tkhv5D",
            "seed-2, Vrg0QecH0JaznRNYAq40zHmsCWCa3Jkp"
    })
    void derive_knownSeed_returnsTheSameKeyForever(String seed, String expectedKey) {
        // setup

        // execution
        String key = SecretKeyGenerator.derive(seed);

        // verifications
        assertThat(key).isEqualTo(expectedKey);
    }

    @Test
    void derive_anySeed_returnsAKeyOfTheGeneratedShape() {
        // setup

        // execution
        String key = SecretKeyGenerator.derive("any seed at all");

        // verifications
        assertThat(SecretKeyGenerator.hasKeyShape(key)).isTrue();
    }

    @Test
    void derive_sameSeedTwice_returnsTheSameKey() {
        // setup
        String first = SecretKeyGenerator.derive("seed-1");

        // execution
        String second = SecretKeyGenerator.derive("seed-1");

        // verifications
        assertThat(second).isEqualTo(first);
    }

    @Test
    void derive_seedThatDiffersInOneCharacter_returnsAnotherKey() {
        // setup
        String first = SecretKeyGenerator.derive("seed-1");

        // execution
        String second = SecretKeyGenerator.derive("seed-2");

        // verifications
        assertThat(second).isNotEqualTo(first);
    }
}
