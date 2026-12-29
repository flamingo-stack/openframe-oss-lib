package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;

import java.util.EnumSet;
import java.util.Set;

import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.IN_ORGANIZATION;

@UtilityClass
public class MdmMachines {

    public static final Set<OsType> OS_TYPES = EnumSet.of(OsType.WINDOWS, OsType.MAC_OS);

    public static boolean isInMdm(Machine machine) {
        return OS_TYPES.contains(machine.getOsType())
                && IN_ORGANIZATION.contains(machine.getStatus())
                && machine.isMdmManaged()
                && !machine.isWiped();
    }
}
