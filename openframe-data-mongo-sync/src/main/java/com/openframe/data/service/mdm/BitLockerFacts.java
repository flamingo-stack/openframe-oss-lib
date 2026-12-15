package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;

import java.util.List;

final class BitLockerFacts {

    // osquery bitlocker_info.protection_status: 0 off, 1 on, 2 unknown
    private static final int PROTECTION_OFF = 0;
    private static final int PROTECTION_ON = 1;
    // osquery bitlocker_info.conversion_status, in Win32_EncryptableVolume order
    private static final List<BitLockerConversionStatus> CONVERSION_STATUSES = List.of(
            BitLockerConversionStatus.FULLY_DECRYPTED,
            BitLockerConversionStatus.FULLY_ENCRYPTED,
            BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS,
            BitLockerConversionStatus.DECRYPTION_IN_PROGRESS,
            BitLockerConversionStatus.ENCRYPTION_PAUSED,
            BitLockerConversionStatus.DECRYPTION_PAUSED);

    private BitLockerFacts() {
    }

    static Boolean bitLockerOn(Integer protectionStatus) {
        if (protectionStatus == null) {
            return null;
        }
        return switch (protectionStatus) {
            case PROTECTION_OFF -> Boolean.FALSE;
            case PROTECTION_ON -> Boolean.TRUE;
            default -> null;
        };
    }

    static BitLockerConversionStatus conversionStatus(Integer conversionStatus) {
        if (conversionStatus == null || conversionStatus < 0 || conversionStatus >= CONVERSION_STATUSES.size()) {
            return null;
        }
        return CONVERSION_STATUSES.get(conversionStatus);
    }
}
