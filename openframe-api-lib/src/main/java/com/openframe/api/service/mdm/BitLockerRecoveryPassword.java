package com.openframe.api.service.mdm;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;

import java.util.regex.Pattern;

@EqualsAndHashCode
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class BitLockerRecoveryPassword {

    private static final Pattern STORED_LAYOUT = Pattern.compile("\\d{6}([ -]?\\d{6}){7}");
    private static final Pattern SEPARATOR = Pattern.compile("[ -]");
    private static final Pattern GROUP_END = Pattern.compile("(\\d{6})(?=\\d)");

    private final String digits;

    static BitLockerRecoveryPassword parse(String stored) {
        String trimmed = stored.strip();
        if (!STORED_LAYOUT.matcher(trimmed).matches()) {
            throw new IllegalStateException("Fleet holds a recovery key that is not a BitLocker recovery password");
        }
        String digits = SEPARATOR.matcher(trimmed).replaceAll("");
        return new BitLockerRecoveryPassword(digits);
    }

    String asOnRecoveryScreen() {
        return GROUP_END.matcher(digits).replaceAll("$1-");
    }

    @Override
    public String toString() {
        return "BitLockerRecoveryPassword[hidden]";
    }
}
