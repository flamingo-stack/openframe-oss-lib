package com.openframe.data.document.device.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.MdmNotSupportedReason;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HostMdmFacts {
    private Boolean enrolled;
    private String mdmName;
    private Boolean server;
    private String editionId;
    private String enrollError;
    private Integer bitLockerConversionStatus;
    private Integer bitLockerProtectionStatus;
    private Instant lastCheckInAt;
    private Instant fleetUpdatedAt;

    // Fleet's name for itself in the host's MDM report
    private static final String FLEET_MDM_NAME = "Fleet";
    // Every Windows Home EditionID starts with Core: Core, CoreN, CoreSingleLanguage, CoreCountrySpecific
    private static final String HOME_EDITION_PREFIX = "core";
    // osquery bitlocker_info.protection_status: 0 off, 1 on, 2 unknown
    private static final int PROTECTION_OFF = 0;
    private static final int PROTECTION_ON = 1;

    public Optional<MdmNotSupportedReason> notSupportedReason() {
        if (Boolean.TRUE.equals(server)) {
            return Optional.of(MdmNotSupportedReason.WINDOWS_SERVER);
        }
        return homeEdition() ? Optional.of(MdmNotSupportedReason.WINDOWS_HOME) : Optional.empty();
    }

    public boolean managedByFleet() {
        return Boolean.TRUE.equals(enrolled) && FLEET_MDM_NAME.equals(mdmName);
    }

    public boolean managedByAnotherMdm() {
        return Boolean.TRUE.equals(enrolled) && !FLEET_MDM_NAME.equals(mdmName);
    }

    public Optional<String> otherMdmName() {
        return managedByAnotherMdm() ? textOf(mdmName) : Optional.empty();
    }

    public Optional<String> enrollmentError() {
        return Optional.ofNullable(enrollError).filter(error -> !error.isBlank());
    }

    public Optional<Boolean> bitLockerOn() {
        if (bitLockerProtectionStatus == null) {
            return Optional.empty();
        }
        return switch (bitLockerProtectionStatus) {
            case PROTECTION_OFF -> Optional.of(Boolean.FALSE);
            case PROTECTION_ON -> Optional.of(Boolean.TRUE);
            default -> Optional.empty();
        };
    }

    public Optional<BitLockerConversionStatus> conversionStatus() {
        return BitLockerConversionStatus.ofOsquery(bitLockerConversionStatus);
    }

    private boolean homeEdition() {
        return textOf(editionId)
                .map(edition -> edition.toLowerCase(Locale.ROOT).startsWith(HOME_EDITION_PREFIX))
                .orElse(false);
    }

    private static Optional<String> textOf(String value) {
        return Optional.ofNullable(value).map(String::strip).filter(text -> !text.isEmpty());
    }
}
