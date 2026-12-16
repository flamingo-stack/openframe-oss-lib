package com.openframe.data.document.device;

import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Optional;

@RequiredArgsConstructor
public enum BitLockerConversionStatus {
    FULLY_DECRYPTED(0),
    FULLY_ENCRYPTED(1),
    ENCRYPTION_IN_PROGRESS(2),
    DECRYPTION_IN_PROGRESS(3),
    ENCRYPTION_PAUSED(4),
    DECRYPTION_PAUSED(5);

    private final int osqueryCode;

    public static Optional<BitLockerConversionStatus> ofOsquery(Integer code) {
        return Optional.ofNullable(code).flatMap(known -> Arrays.stream(values())
                .filter(status -> status.osqueryCode == known)
                .findFirst());
    }
}
