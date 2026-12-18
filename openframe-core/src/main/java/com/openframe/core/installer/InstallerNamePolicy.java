package com.openframe.core.installer;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.lang.Character.UnicodeScript.CYRILLIC;
import static java.lang.Character.UnicodeScript.GREEK;
import static java.lang.Character.UnicodeScript.LATIN;

@Component
@RequiredArgsConstructor
public class InstallerNamePolicy {

    private static final String LOOK_ALIKES = "авекмнорстухіјѕαβεικνορτυχ01345@$";
    private static final String LATIN_LETTERS = "abekmhopctyxijsabeikvoptuxoleasas";
    private static final Set<String> GENERIC_WORDS = Set.of("support", "help", "desk", "tech", "it");
    private static final int SHORT_TOKEN_MAX_LENGTH = 3;
    private static final Pattern OUTSIDE_A_TO_Z = Pattern.compile("[^a-z]+");

    private final InstallerNamePolicyProperties properties;

    public InstallerNameVerdict verdict(String tenantId, String name, String slug) {
        List<Brand> brands = configuredBrands();
        if (brands.isEmpty() || properties.getAllowedTenantIds().contains(tenantId)) {
            return InstallerNameVerdict.allowed();
        }
        if (mixesLatinWithCyrillicOrGreek(name)) {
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

    private static boolean mixesLatinWithCyrillicOrGreek(String name) {
        Set<Character.UnicodeScript> scripts = name.codePoints()
                .filter(Character::isLetter)
                .mapToObj(Character.UnicodeScript::of)
                .collect(Collectors.toSet());
        boolean cyrillicOrGreek = scripts.contains(CYRILLIC) || scripts.contains(GREEK);
        return scripts.contains(LATIN) && cyrillicOrGreek;
    }

    private static InstallerNameVerdict brandVerdict(String text, List<Brand> brands, InstallerNameRule rule) {
        if (!StringUtils.hasText(text)) {
            return InstallerNameVerdict.allowed();
        }
        String normalized = normalize(text);
        Set<String> words = Arrays.stream(OUTSIDE_A_TO_Z.split(normalized)).collect(Collectors.toSet());
        String letters = lettersOf(normalized);
        return brands.stream()
                .filter(brand -> brand.isFoundIn(words, letters))
                .findFirst()
                .map(brand -> InstallerNameVerdict.refused(rule, brand.getEntry()))
                .orElse(InstallerNameVerdict.allowed());
    }

    private static String normalize(String text) {
        String compatible = Normalizer.normalize(text, Normalizer.Form.NFKC);
        String lowerCase = compatible.toLowerCase(Locale.ROOT);
        return lowerCase.chars()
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

    @Getter
    @AllArgsConstructor
    private static class Brand {

        private final String entry;
        private final String letters;

        static Brand of(String configured) {
            String entry = configured.trim();
            String normalized = normalize(entry);
            String letters = lettersOf(normalized);
            return new Brand(entry, letters);
        }

        boolean isMatchable() {
            return !letters.isEmpty() && !GENERIC_WORDS.contains(letters);
        }

        boolean isFoundIn(Set<String> words, String textLetters) {
            return letters.length() <= SHORT_TOKEN_MAX_LENGTH ? words.contains(letters) : textLetters.contains(letters);
        }
    }
}
