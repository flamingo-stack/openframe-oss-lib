package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;

import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.IN_ORGANIZATION;

@UtilityClass
public class WindowsMdmMachines {

    public static boolean isInMdm(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS
                && IN_ORGANIZATION.contains(machine.getStatus())
                && machine.isMdmManaged()
                && !machine.isWiped();
    }
}
