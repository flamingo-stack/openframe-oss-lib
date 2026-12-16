package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;
import org.springframework.data.mongodb.core.query.Criteria;

import java.util.List;

import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.IN_ORGANIZATION;

// isInMdm(Machine) and inMdm(tenantId) are the same rule for one PC and as a query
@UtilityClass
public class WindowsMdmMachines {

    private static final String TENANT_ID = "tenantId";
    private static final String OS_TYPE = "osType";
    private static final String STATUS = "status";
    private static final String ENROLLMENT_STATE = "mdmEnrollment.state";
    private static final String WIPE_STATE = "wipe.state";
    private static final List<String> IN_ORGANIZATION_NAMES = IN_ORGANIZATION.stream().map(Enum::name).toList();

    public static boolean isInMdm(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS
                && IN_ORGANIZATION.contains(machine.getStatus())
                && machine.isMdmManaged()
                && !machine.isWiped();
    }

    public static Criteria inMdm(String tenantId) {
        return inMdm(Criteria.where(TENANT_ID).is(tenantId));
    }

    public static Criteria inMdm() {
        return inMdm(new Criteria());
    }

    private static Criteria inMdm(Criteria scope) {
        return scope.and(OS_TYPE).is(OsType.WINDOWS.name())
                .and(STATUS).in(IN_ORGANIZATION_NAMES)
                .and(ENROLLMENT_STATE).is(DeviceMdmEnrollmentState.MANAGED.name())
                .and(WIPE_STATE).ne(DeviceWipeState.WIPED.name());
    }
}
