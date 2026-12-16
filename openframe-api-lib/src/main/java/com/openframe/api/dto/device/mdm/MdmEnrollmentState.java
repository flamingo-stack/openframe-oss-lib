package com.openframe.api.dto.device.mdm;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum MdmEnrollmentState {
    MANAGED(MdmStatus.ENROLLED),
    PENDING(MdmStatus.PENDING),
    UNENROLLED(MdmStatus.PENDING),
    NOT_SUPPORTED(MdmStatus.NOT_SUPPORTED),
    OTHER_MDM(MdmStatus.OTHER_MDM),
    ENROLLMENT_FAILED(MdmStatus.ENROLLMENT_FAILED),
    WIPED(MdmStatus.WIPED);

    private final MdmStatus status;
}
