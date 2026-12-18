package com.openframe.core.installer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerNamePolicyTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String ALLOWED_TENANT_ID = "tenant-allowed";
    private static final String SLUG = "acme";
    private static final String INNOCENT_NAME = "Acme IT";
    private static final List<String> BRANDS = List.of("microsoft", "apple", "paypal", "avast", "geek squad",
            "best buy", "windows", "office 365", "irs", "ssa", "fbi");

    private InstallerNamePolicyProperties properties;
    private InstallerNamePolicy policy;

    @BeforeEach
    void setUp() {
        properties = new InstallerNamePolicyProperties();
        properties.setBrands(new ArrayList<>(BRANDS));
        properties.setAllowedTenantIds(new LinkedHashSet<>(Set.of(ALLOWED_TENANT_ID)));
        policy = new InstallerNamePolicy(properties);
    }

    @ParameterizedTest
    @MethodSource("namesPosingAsBrands")
    void verdict_nameWithBrand_refusedNamingTheBrand(String name, String brand) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::isAllowed, InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(false, InstallerNameRule.BRAND_IN_NAME, brand);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pаypal IT", "Αpple Help", "Acme Тech", "Micrօsoft"})
    void verdict_latinMixedWithCyrillicOrGreek_refusedAsMixedScripts(String name) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::isAllowed, InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(false, InstallerNameRule.MIXED_SCRIPTS, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Acme Tech Support",
            "Технічна підтримка",
            "Τεχνική Υποστήριξη",
            "First IT",
            "Massachusetts IT",
            "Fibre Networks"
    })
    void verdict_nameInOneScriptWithoutBrand_allowed(String name) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Window Solutions", "Java Studio", "Office Essentials IT"})
    void verdict_brandOnlyAcrossPartsOfNeighbouringWords_allowed(String name) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"window-solutions", "java-studio"})
    void verdict_slugWithBrandOnlyAcrossPartsOfNeighbouringWords_allowed(String slug) {
        // setup
        String name = INNOCENT_NAME;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("slugsPosingAsBrands")
    void verdict_slugWithBrand_refusedDespiteAnInnocentName(String slug, String brand) {
        // setup
        String name = INNOCENT_NAME;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::isAllowed, InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(false, InstallerNameRule.BRAND_IN_SLUG, brand);
    }

    @ParameterizedTest
    @ValueSource(strings = {"firstit", "massachusetts-it", "acme-tech-support"})
    void verdict_slugWithoutBrand_allowed(String slug) {
        // setup
        String name = INNOCENT_NAME;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void verdict_noSlug_onlyTheNameChecked(String slug) {
        // setup
        String name = INNOCENT_NAME;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("namesAndSlugsThatHit")
    void verdict_allowListedTenant_allowedDespiteAHit(String name, String slug) {
        // setup
        String tenantId = ALLOWED_TENANT_ID;

        // execution
        InstallerNameVerdict verdict = policy.verdict(tenantId, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("namesAndSlugsThatHit")
    void verdict_emptyBrandList_everyRuleOff(String name, String slug) {
        // setup
        properties.setBrands(new ArrayList<>());

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @Test
    void verdict_genericOrBlankWordsConfigured_blockNothing() {
        // setup
        properties.setBrands(new ArrayList<>(List.of("support", "Help", "desk", "TECH", "it", " ", "")));

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, "Acme Tech Support Help Desk IT", "it-help-desk");

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @Test
    void verdict_genericWordsConfiguredNextToABrand_theBrandStillRefused() {
        // setup
        properties.setBrands(new ArrayList<>(List.of("support", "it", "microsoft")));

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, "Microsoft IT Support", SLUG);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_NAME, "microsoft");
    }

    @Test
    void verdict_brandEntryWithCapitalsAndSpaces_matchedAfterNormalization() {
        // setup
        properties.setBrands(new ArrayList<>(List.of("  Geek Squad ")));

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, "GEEKSQUAD Helpers", SLUG);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_NAME, "Geek Squad");
    }

    @Test
    void verdict_brandSpelledOnlyWithCyrillicAndGreekLookAlikes_refusedNamingTheBrand() {
        // setup
        String name = "аνаѕт";

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, SLUG);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_NAME, "avast");
    }

    @ParameterizedTest
    @MethodSource("namesWithVariantLetters")
    void verdict_variantLetters_normalizedBeforeTheBrandCheck(String name, String brand) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_NAME, brand);
    }

    @ParameterizedTest
    @MethodSource("namesWithSingleLetterWords")
    void verdict_singleLetterWords_readTogetherForShortBrands(String name, String brand) {
        // setup
        String slug = SLUG;

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_NAME, brand);
    }

    @Test
    void verdict_multiWordGenericEntriesConfigured_blockNothing() {
        // setup
        properties.setBrands(new ArrayList<>(List.of("tech support", "help desk", "IT Support", "microsoft")));

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, "Acme Tech Support Help Desk", "acme-it-support");

        // verifications
        assertThat(verdict.isAllowed()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void verdict_noName_onlyTheSlugChecked(String name) {
        // setup
        String slug = "paypal";

        // execution
        InstallerNameVerdict verdict = policy.verdict(TENANT_ID, name, slug);

        // verifications
        assertThat(verdict)
                .extracting(InstallerNameVerdict::getRule, InstallerNameVerdict::getBrand)
                .containsExactly(InstallerNameRule.BRAND_IN_SLUG, "paypal");
    }

    private static Stream<Arguments> namesWithVariantLetters() {
        return Stream.of(
                Arguments.of("Mícrosoft Support", "microsoft"),
                Arguments.of("Mıcrosoft Support", "microsoft"),
                Arguments.of("Paypał", "paypal"),
                Arguments.of("Micro\u0301soft", "microsoft"),
                Arguments.of("İRS Help", "irs"),
                Arguments.of("Аррӏе", "apple"),
                Arguments.of("M1crosoft IT", "microsoft"),
                Arguments.of("W1ndows Help", "windows"),
                Arguments.of("1RS Help", "irs"));
    }

    private static Stream<Arguments> namesWithSingleLetterWords() {
        return Stream.of(
                Arguments.of("F.B.I. Partners", "fbi"),
                Arguments.of("F B I Help", "fbi"),
                Arguments.of("I.R.S. Consulting", "irs"),
                Arguments.of("A Plus F.B.I. Partners", "fbi"),
                Arguments.of("Partners Of The F.B.I.", "fbi"));
    }

    private static Stream<Arguments> namesPosingAsBrands() {
        return Stream.of(
                Arguments.of("Micr0soft Support", "microsoft"),
                Arguments.of("P@yP4l Help", "paypal"),
                Arguments.of("Micro$oft", "microsoft"),
                Arguments.of("Geek-Squad Services", "geek squad"),
                Arguments.of("Office 365 Help", "office 365"),
                Arguments.of("Best.Buy Tech", "best buy"),
                Arguments.of("Ｍｉｃｒｏｓｏｆｔ IT", "microsoft"),
                Arguments.of("FBI Partners", "fbi"),
                Arguments.of("IRS Help Desk", "irs"),
                Arguments.of("Pineapple IT", "apple"),
                Arguments.of("Micro Soft Support", "microsoft"),
                Arguments.of("Pay Pal Help", "paypal"),
                Arguments.of("Windows Defender Pro", "windows"),
                Arguments.of("Acme Microsoft", "microsoft"));
    }

    private static Stream<Arguments> slugsPosingAsBrands() {
        return Stream.of(
                Arguments.of("micr0soft-help", "microsoft"),
                Arguments.of("fbi-help", "fbi"),
                Arguments.of("paypal", "paypal"),
                Arguments.of("geek-squad-it", "geek squad"),
                Arguments.of("acme-pay-pal", "paypal"));
    }

    private static Stream<Arguments> namesAndSlugsThatHit() {
        return Stream.of(
                Arguments.of("Micr0soft Support", SLUG),
                Arguments.of("Pаypal IT", SLUG),
                Arguments.of(INNOCENT_NAME, "paypal"));
    }
}
