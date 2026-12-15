package com.openframe.data.document.device;

import java.util.Arrays;
import java.util.Optional;

public enum BitLockerConversionStatus {
    FULLY_DECRYPTED(0),
    FULLY_ENCRYPTED(1),
    ENCRYPTION_IN_PROGRESS(2),
    DECRYPTION_IN_PROGRESS(3),
    ENCRYPTION_PAUSED(4),
    DECRYPTION_PAUSED(5);

    // osquery bitlocker_info.conversion_status, in Win32_EncryptableVolume order
    private final int osqueryCode;

    BitLockerConversionStatus(int osqueryCode) {
        this.osqueryCode = osqueryCode;
    }

    public static Optional<BitLockerConversionStatus> ofOsquery(Integer code) {
        return Optional.ofNullable(code).flatMap(known -> Arrays.stream(values())
                .filter(status -> status.osqueryCode == known)
                .findFirst());
    }
}
