package com.openframe.core.installer;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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

    private static List<String> wordsOf(String normalized) {
        List<String> words = new ArrayList<>();
        StringBuilder singleLetters = new StringBuilder();
        for (String word : OUTSIDE_A_TO_Z.split(normalized)) {
            if (word.length() == 1) {
                singleLetters.append(word);
            } else if (!word.isEmpty()) {
                moveInto(words, singleLetters);
                words.add(word);
            }
        }
        moveInto(words, singleLetters);
        return words;
    }

    private static void moveInto(List<String> words, StringBuilder singleLetters) {
        if (!singleLetters.isEmpty()) {
            String joined = singleLetters.toString();
            words.add(joined);
            singleLetters.setLength(0);
        }
    }

    @Getter
    @AllArgsConstructor
    private static class Brand {

        private final String entry;
        private final String letters;
        private final List<String> words;

        static Brand of(String configured) {
            String entry = configured.trim();
            String normalized = normalize(entry);
            String letters = lettersOf(normalized);
            List<String> words = wordsOf(normalized);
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

        private final List<String> words;

        static Reading of(String text) {
            String normalized = normalize(text);
            List<String> words = wordsOf(normalized);
            return new Reading(words);
        }

        boolean contains(Brand brand) {
            String brandLetters = brand.getLetters();
            if (brand.isShortToken()) {
                return words.contains(brandLetters);
            }
            return isInsideOneWord(brandLetters) || spansWholeWords(brandLetters);
        }

        private boolean isInsideOneWord(String brandLetters) {
            return words.stream().anyMatch(word -> word.contains(brandLetters));
        }

        private boolean spansWholeWords(String brandLetters) {
            int length = brandLetters.length();
            return IntStream.range(0, words.size())
                    .mapToObj(start -> joinedFrom(start, length))
                    .anyMatch(brandLetters::equals);
        }

        private String joinedFrom(int start, int length) {
            StringBuilder joined = new StringBuilder();
            for (int next = start; next < words.size() && joined.length() < length; next++) {
                String word = words.get(next);
                joined.append(word);
            }
            return joined.toString();
        }
    }
}
