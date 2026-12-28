package com.openframe.api.service.mdm;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.DiskEncryptionResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.api.dto.device.mdm.MdmPlatform;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.mdm.DeviceMdmStatuses;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DeviceMdmService {

    private final DeviceMdmResponseMapper deviceMdmResponseMapper;

    public boolean isMdmPlatform(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS;
    }

    public boolean hasMdm(Machine machine) {
        return isMdmPlatform(machine) || (machine.isMac() && machine.hasMdmRecord());
    }

    public DeviceMdmResponse mdmOf(Machine machine) {
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment() == null
                ? new DeviceMdmEnrollment()
                : machine.getMdmEnrollment();
        MdmEnrollmentState state = stateOf(machine);
        DeviceMdmStatus status = DeviceMdmStatuses.of(machine);
        List<MdmDeviceActionAvailability> actions = new DeviceMdmMenu(machine).actions();
        LockResponse lock = deviceMdmResponseMapper.toLockResponse(machine.getLock());
        WipeResponse wipe = deviceMdmResponseMapper.toWipeResponse(machine.getWipe());
        boolean mac = machine.isMac();
        MdmPlatform platform = mac ? MdmPlatform.MAC_OS : MdmPlatform.WINDOWS;
        DiskEncryptionResponse diskEncryption = mac ? null : deviceMdmResponseMapper.toDiskEncryptionResponse(machine);
        return DeviceMdmResponse.builder()
                .status(status)
                .state(state)
                .platform(platform)
                .notSupportedReason(enrollment.getNotSupportedReason())
                .otherMdmName(enrollment.getOtherMdmName())
                .actions(actions)
                .lock(lock)
                .wipe(wipe)
                .diskEncryption(diskEncryption)
                .enrolledAt(enrollment.getEnrolledAt())
                .unenrolledAt(enrollment.getUnenrolledAt())
                .enrollmentError(enrollment.getEnrollmentError())
                .lastCheckInAt(enrollment.getLastCheckInAt())
                .build();
    }

    private MdmEnrollmentState stateOf(Machine machine) {
        if (machine.isWiped()) {
            return MdmEnrollmentState.WIPED;
        }
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment();
        if (enrollment == null || enrollment.getState() == null) {
            return MdmEnrollmentState.PENDING;
        }
        String storedState = enrollment.getState().name();
        return MdmEnrollmentState.valueOf(storedState);
    }
}
