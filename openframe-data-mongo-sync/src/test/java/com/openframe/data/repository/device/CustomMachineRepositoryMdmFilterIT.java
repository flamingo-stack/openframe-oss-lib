package com.openframe.data.repository.device;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.filter.MachineQueryFilter;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.service.mdm.DeviceMdmStatuses;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomMachineRepositoryMdmFilterIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-mdm-filter-it";
    private static final String OTHER_TENANT = "tenant-mdm-filter-it-other";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineRepository repository;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Machine.class);
    }

    @Test
    void findMachineIds_eachMdmStatus_exactlyThePcsWhoseFactsGiveThatStatus() {
        // setup
        List<Machine> machines = everyCombinationOfMdmFacts();
        machines.forEach(mongoTemplate::save);

        // execution and verifications
        for (DeviceMdmStatus status : DeviceMdmStatus.values()) {
            List<String> expected = machines.stream()
                    .filter(machine -> DeviceMdmStatuses.of(machine) == status)
                    .map(Machine::getMachineId)
                    .sorted()
                    .toList();
            MachineQueryFilter filter = MachineQueryFilter.builder().mdmStatuses(List.of(status)).build();
            List<String> matched = repository.findMachineIds(TENANT, filter, "").stream().sorted().toList();
            assertThat(matched).as(status.name()).isEqualTo(expected);
        }
    }

    @Test
    void findMachineIds_eachDiskEncryptionState_exactlyThePcsWhoseFactsGiveThatState() {
        // setup
        List<Machine> machines = everyCombinationOfDiskEncryptionFacts();
        machines.forEach(mongoTemplate::save);

        // execution and verifications
        for (DiskEncryptionState state : DiskEncryptionState.values()) {
            List<String> expected = machines.stream()
                    .filter(machine -> DiskEncryptionStates.of(machine) == state)
                    .map(Machine::getMachineId)
                    .sorted()
                    .toList();
            MachineQueryFilter filter = MachineQueryFilter.builder().diskEncryptionStates(List.of(state)).build();
            List<String> matched = repository.findMachineIds(TENANT, filter, "").stream().sorted().toList();
            assertThat(matched).as(state.name()).isEqualTo(expected);
        }
    }

    @Test
    void findMachineIds_severalMdmStatuses_pcsInAnyOfThem() {
        // setup
        save("locked", OsType.WINDOWS, null, DeviceLockState.LOCKED, DeviceMdmEnrollmentState.MANAGED);
        save("wiped", OsType.WINDOWS, DeviceWipeState.WIPED, null, DeviceMdmEnrollmentState.MANAGED);
        save("enrolled", OsType.WINDOWS, null, null, DeviceMdmEnrollmentState.MANAGED);
        MachineQueryFilter filter = MachineQueryFilter.builder()
                .mdmStatuses(List.of(DeviceMdmStatus.LOCKED, DeviceMdmStatus.WIPED)).build();

        // execution
        List<String> machineIds = repository.findMachineIds(TENANT, filter, "");

        // verifications
        assertThat(machineIds).containsExactlyInAnyOrder("locked", "wiped");
    }

    @Test
    void findMachineIds_mdmStatusAndDiskEncryptionState_pcsInBoth() {
        // setup
        Machine encryptedLocked = machine("encrypted-locked", OsType.WINDOWS, null, DeviceLockState.LOCKED,
                DeviceMdmEnrollmentState.MANAGED);
        encryptedLocked.setDiskEncryption(encrypted());
        Machine encryptedEnrolled = machine("encrypted-enrolled", OsType.WINDOWS, null, null,
                DeviceMdmEnrollmentState.MANAGED);
        encryptedEnrolled.setDiskEncryption(encrypted());
        Machine plainLocked = machine("plain-locked", OsType.WINDOWS, null, DeviceLockState.LOCKED,
                DeviceMdmEnrollmentState.MANAGED);
        List.of(encryptedLocked, encryptedEnrolled, plainLocked).forEach(mongoTemplate::save);
        MachineQueryFilter filter = MachineQueryFilter.builder()
                .mdmStatuses(List.of(DeviceMdmStatus.LOCKED))
                .diskEncryptionStates(List.of(DiskEncryptionState.ENCRYPTED))
                .build();

        // execution
        List<String> machineIds = repository.findMachineIds(TENANT, filter, "");

        // verifications
        assertThat(machineIds).containsExactly("encrypted-locked");
    }

    @Test
    void findMachineIds_mdmStatusOfAnotherTenantsPc_notMatched() {
        // setup
        save("locked", OsType.WINDOWS, null, DeviceLockState.LOCKED, DeviceMdmEnrollmentState.MANAGED);
        Machine foreign = machine("foreign-locked", OsType.WINDOWS, null, DeviceLockState.LOCKED,
                DeviceMdmEnrollmentState.MANAGED);
        foreign.setTenantId(OTHER_TENANT);
        mongoTemplate.save(foreign);
        MachineQueryFilter filter = MachineQueryFilter.builder().mdmStatuses(List.of(DeviceMdmStatus.LOCKED)).build();

        // execution
        List<String> machineIds = repository.findMachineIds(TENANT, filter, "");

        // verifications
        assertThat(machineIds).containsExactly("locked");
    }

    private static List<Machine> everyCombinationOfMdmFacts() {
        List<OsType> osTypes = Arrays.asList(OsType.WINDOWS, OsType.MAC_OS, null);
        List<DeviceWipeState> wipes = new ArrayList<>(Arrays.asList(DeviceWipeState.values()));
        wipes.add(null);
        List<DeviceLockState> locks = new ArrayList<>(Arrays.asList(DeviceLockState.values()));
        locks.add(null);
        List<DeviceMdmEnrollmentState> enrollments = new ArrayList<>(Arrays.asList(DeviceMdmEnrollmentState.values()));
        enrollments.add(null);
        List<Machine> machines = new ArrayList<>();
        int index = 0;
        for (OsType osType : osTypes) {
            for (DeviceWipeState wipe : wipes) {
                for (DeviceLockState lock : locks) {
                    for (DeviceMdmEnrollmentState enrollment : enrollments) {
                        machines.add(machine("m" + index++, osType, wipe, lock, enrollment));
                    }
                }
            }
        }
        Machine noEnrollment = machine("no-enrollment", OsType.WINDOWS, null, null, null);
        noEnrollment.setMdmEnrollment(null);
        machines.add(noEnrollment);
        Machine macWithoutEnrollment = machine("mac-no-enrollment", OsType.MAC_OS, null, null, null);
        macWithoutEnrollment.setMdmEnrollment(null);
        machines.add(macWithoutEnrollment);
        return machines;
    }

    private static List<Machine> everyCombinationOfDiskEncryptionFacts() {
        List<BitLockerConversionStatus> conversions = new ArrayList<>(Arrays.asList(BitLockerConversionStatus.values()));
        conversions.add(null);
        List<Machine> machines = new ArrayList<>();
        int index = 0;
        for (boolean required : List.of(true, false)) {
            for (BitLockerConversionStatus conversion : conversions) {
                for (boolean keyStored : List.of(true, false)) {
                    for (String error : Arrays.asList(null, "TPM not found")) {
                        DeviceDiskEncryption encryption = DeviceDiskEncryption.builder().required(required)
                                .conversionStatus(conversion).recoveryKeyStored(keyStored).error(error).build();
                        for (OsType osType : List.of(OsType.WINDOWS, OsType.MAC_OS)) {
                            Machine machine = machine("d" + index++, osType, null, null,
                                    DeviceMdmEnrollmentState.MANAGED);
                            machine.setDiskEncryption(encryption);
                            machines.add(machine);
                        }
                    }
                }
            }
        }
        for (Machine outsideMdm : List.of(
                machine("pending-enrollment", OsType.WINDOWS, null, null, DeviceMdmEnrollmentState.PENDING),
                machine("wiped", OsType.WINDOWS, DeviceWipeState.WIPED, null, DeviceMdmEnrollmentState.MANAGED),
                machine("unknown-os", null, null, null, DeviceMdmEnrollmentState.MANAGED),
                archived())) {
            outsideMdm.setDiskEncryption(encrypted());
            machines.add(outsideMdm);
        }
        machines.add(machine("no-disk-encryption", OsType.WINDOWS, null, null, DeviceMdmEnrollmentState.MANAGED));
        return machines;
    }

    private static Machine archived() {
        Machine machine = machine("archived", OsType.WINDOWS, null, null, DeviceMdmEnrollmentState.MANAGED);
        machine.setStatus(DeviceStatus.ARCHIVED);
        return machine;
    }

    private static DeviceDiskEncryption encrypted() {
        return DeviceDiskEncryption.builder().required(true)
                .conversionStatus(BitLockerConversionStatus.FULLY_ENCRYPTED).recoveryKeyStored(true).build();
    }

    private void save(String machineId, OsType osType, DeviceWipeState wipe, DeviceLockState lock,
                      DeviceMdmEnrollmentState enrollment) {
        mongoTemplate.save(machine(machineId, osType, wipe, lock, enrollment));
    }

    private static Machine machine(String machineId, OsType osType, DeviceWipeState wipe, DeviceLockState lock,
                                   DeviceMdmEnrollmentState enrollment) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT);
        machine.setOsType(osType);
        machine.setStatus(DeviceStatus.ONLINE);
        if (wipe != null) {
            machine.setWipe(DeviceWipe.builder().state(wipe).build());
        }
        if (lock != null) {
            machine.setLock(DeviceLock.builder().state(lock).build());
        }
        DeviceMdmEnrollment mdmEnrollment = new DeviceMdmEnrollment();
        mdmEnrollment.setState(enrollment);
        machine.setMdmEnrollment(mdmEnrollment);
        return machine;
    }
}
