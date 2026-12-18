package com.openframe.core.installer;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.lang.Character.UnicodeScript.ARMENIAN;
import static java.lang.Character.UnicodeScript.CYRILLIC;
import static java.lang.Character.UnicodeScript.GREEK;
import static java.lang.Character.UnicodeScript.LATIN;

@Component
@RequiredArgsConstructor
public class InstallerNamePolicy {

    private static final String LOOK_ALIKES = "авекмнорстухіјѕӏԁһԛԝαβεικνορτυχօսոհıłøđħ01345@$";
    private static final String LATIN_LETTERS = "abekmhopctyxijsldhqwabeikvoptuxounhilodholeasas";
    private static final Set<Character.UnicodeScript> LATIN_LOOK_ALIKE_SCRIPTS = Set.of(CYRILLIC, GREEK, ARMENIAN);
    private static final Set<String> GENERIC_WORDS = Set.of("support", "help", "desk", "tech", "it");
    private static final int SHORT_TOKEN_MAX_LENGTH = 3;
    private static final char DIGIT_ONE = '1';
    private static final char LETTER_I = 'i';
    private static final Pattern OUTSIDE_A_TO_Z = Pattern.compile("[^a-z]+");
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

    private final InstallerNamePolicyProperties properties;

    public InstallerNameVerdict verdict(String tenantId, String name, String slug) {
        List<Brand> brands = configuredBrands();
        if (brands.isEmpty() || properties.getAllowedTenantIds().contains(tenantId)) {
            return InstallerNameVerdict.allowed();
        }
        if (StringUtils.hasText(name) && mixesLatinWithLookAlikeScripts(name)) {
            return InstallerNameVerdict.refused(InstallerNameRule.MIXED_SCRIPTS, null);
        }
        InstallerNameVerdict nameVerdict = brandVerdict(name, brands, InstallerNameRule.BRAND_IN_NAME);
        if (!nameVerdict.isAllowed()) {
            return nameVerdict;
        }
        return brandVerdict(slug, brands, InstallerNameRule.BRAND_IN_SLUG);
    }

    private List<Brand> configuredBrands() {
        return properties.getBrands().stream()
                .filter(StringUtils::hasText)
                .map(Brand::of)
                .filter(Brand::isMatchable)
                .toList();
    }

    private static boolean mixesLatinWithLookAlikeScripts(String name) {
        Set<Character.UnicodeScript> scripts = name.codePoints()
                .filter(Character::isLetter)
                .mapToObj(Character.UnicodeScript::of)
                .collect(Collectors.toSet());
        boolean lookAlikeScript = scripts.stream().anyMatch(LATIN_LOOK_ALIKE_SCRIPTS::contains);
        return scripts.contains(LATIN) && lookAlikeScript;
    }

    private static InstallerNameVerdict brandVerdict(String text, List<Brand> brands, InstallerNameRule rule) {
        if (!StringUtils.hasText(text)) {
            return InstallerNameVerdict.allowed();
        }
        String readingOneAsI = text.replace(DIGIT_ONE, LETTER_I);
        return Stream.of(text, readingOneAsI)
                .distinct()
                .map(Reading::of)
                .flatMap(reading -> brands.stream().filter(reading::contains))
                .findFirst()
                .map(brand -> refusedFor(rule, brand))
                .orElseGet(InstallerNameVerdict::allowed);
    }

    private static InstallerNameVerdict refusedFor(InstallerNameRule rule, Brand brand) {
        String entry = brand.getEntry();
        return InstallerNameVerdict.refused(rule, entry);
    }

    private static String normalize(String text) {
        String compatible = Normalizer.normalize(text, Normalizer.Form.NFKC);
        String lowerCase = compatible.toLowerCase(Locale.ROOT);
        String decomposed = Normalizer.normalize(lowerCase, Normalizer.Form.NFD);
        String unmarked = COMBINING_MARKS.matcher(decomposed).replaceAll("");
        return unmarked.chars()
                .map(InstallerNamePolicy::toLatin)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }

    private static int toLatin(int character) {
        int lookAlike = LOOK_ALIKES.indexOf(character);
        return lookAlike < 0 ? character : LATIN_LETTERS.charAt(lookAlike);
    }

    private static String lettersOf(String normalized) {
        return OUTSIDE_A_TO_Z.matcher(normalized).replaceAll("");
    }

    private static Set<String> wordsOf(String normalized) {
        String[] split = OUTSIDE_A_TO_Z.split(normalized);
        List<String> words = Arrays.asList(split);
        Set<String> found = new HashSet<>(words);
        StringBuilder singleLetters = new StringBuilder();
        for (String word : words) {
            if (word.length() == 1) {
                singleLetters.append(word);
            } else {
                found.add(singleLetters.toString());
                singleLetters.setLength(0);
            }
        }
        found.add(singleLetters.toString());
        return found;
    }

    @Getter
    @AllArgsConstructor
    private static class Brand {

        private final String entry;
        private final String letters;
        private final Set<String> words;

        static Brand of(String configured) {
            String entry = configured.trim();
            String normalized = normalize(entry);
            String letters = lettersOf(normalized);
            Set<String> words = wordsOf(normalized);
            words.remove("");
            return new Brand(entry, letters, words);
        }

        boolean isMatchable() {
            return !letters.isEmpty() && !GENERIC_WORDS.containsAll(words);
        }

        boolean isShortToken() {
            return letters.length() <= SHORT_TOKEN_MAX_LENGTH;
        }
    }

    @AllArgsConstructor
    private static class Reading {

        private final Set<String> words;
        private final String letters;

        static Reading of(String text) {
            String normalized = normalize(text);
            Set<String> words = wordsOf(normalized);
            String letters = lettersOf(normalized);
            return new Reading(words, letters);
        }

        boolean contains(Brand brand) {
            String brandLetters = brand.getLetters();
            return brand.isShortToken() ? words.contains(brandLetters) : letters.contains(brandLetters);
        }
    }
}
