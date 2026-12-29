package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import com.openframe.data.service.mdm.MdmMachines;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DiskEncryptionDeviceRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-disk-encryption-it";
    private static final String OTHER_TENANT_ID = "tenant-disk-encryption-it-other";
    private static final String NORTHWIND = "org-northwind";
    private static final String HARBOR = "org-harbor";
    private static final String ID_PREFIX = "disk-encryption-it-";

    @Autowired
    private MongoTemplate mongoTemplate;

    private DiskEncryptionDeviceRepository repository;

    @BeforeEach
    void setUp() {
        repository = new DiskEncryptionDeviceRepository(mongoTemplate);
        mongoTemplate.remove(Query.query(Criteria.where("machineId").regex("^" + ID_PREFIX)), Machine.class);
    }

    @Test
    void page_eachStateMatchesExactlyThePcsWhoseFactsGiveThatState() {
        // setup
        List<Machine> machines = everyCombinationOfFacts();
        machines.forEach(mongoTemplate::save);

        // execution and verifications
        for (DiskEncryptionState state : DiskEncryptionStates.IN_MDM) {
            List<String> expected = machines.stream()
                    .filter(machine -> DiskEncryptionStates.of(machine) == state)
                    .map(Machine::getMachineId)
                    .sorted()
                    .toList();
            List<String> matched = repository.page(TENANT_ID, List.of(NORTHWIND), Set.of(state), "", 1000).stream()
                    .map(Machine::getMachineId)
                    .toList();
            assertThat(matched).as(state.name()).isEqualTo(expected);
        }
        long inMdm = machines.stream().filter(MdmMachines::isInMdm).count();
        assertThat(repository.count(TENANT_ID, List.of(NORTHWIND), DiskEncryptionStates.IN_MDM)).isEqualTo(inMdm);
    }

    @Test
    void page_sortedByMachineIdAfterTheCursorAndLimitedToTheOrganizations() {
        // setup
        Stream.of("c", "a", "b").map(id -> machine(id, NORTHWIND, TENANT_ID, pending())).forEach(mongoTemplate::save);
        mongoTemplate.save(machine("d", HARBOR, TENANT_ID, pending()));
        mongoTemplate.save(machine("e", NORTHWIND, OTHER_TENANT_ID, pending()));

        // execution
        List<Machine> first = repository.page(TENANT_ID, List.of(NORTHWIND), Set.of(DiskEncryptionState.PENDING),
                "", 2);
        List<Machine> next = repository.page(TENANT_ID, List.of(NORTHWIND), Set.of(DiskEncryptionState.PENDING),
                ID_PREFIX + "b", 2);
        long count = repository.count(TENANT_ID, List.of(NORTHWIND), Set.of(DiskEncryptionState.PENDING));

        // verifications
        assertThat(first).extracting(Machine::getMachineId).containsExactly(ID_PREFIX + "a", ID_PREFIX + "b");
        assertThat(next).extracting(Machine::getMachineId).containsExactly(ID_PREFIX + "c");
        assertThat(count).isEqualTo(3);
    }

    @Test
    void countByOrganization_countsOnlyThisTenantsPcsInTheGivenStates() {
        // setup
        mongoTemplate.save(machine("a", NORTHWIND, TENANT_ID, encrypted()));
        mongoTemplate.save(machine("b", NORTHWIND, TENANT_ID, pending()));
        mongoTemplate.save(machine("c", HARBOR, TENANT_ID, pending()));
        mongoTemplate.save(machine("d", HARBOR, OTHER_TENANT_ID, encrypted()));

        // execution
        Map<String, Integer> inMdm = repository.countByOrganization(TENANT_ID, DiskEncryptionStates.IN_MDM);
        Map<String, Integer> encrypted = repository.countByOrganization(TENANT_ID, Set.of(DiskEncryptionState.ENCRYPTED));

        // verifications
        assertThat(inMdm).containsExactlyInAnyOrderEntriesOf(Map.of(NORTHWIND, 2, HARBOR, 1));
        assertThat(encrypted).containsExactlyInAnyOrderEntriesOf(Map.of(NORTHWIND, 1));
    }

    @Test
    void page_noOrganizationOrNoState_nothing() {
        // setup
        mongoTemplate.save(machine("a", NORTHWIND, TENANT_ID, pending()));

        // execution and verifications
        assertThat(repository.page(TENANT_ID, List.of(), DiskEncryptionStates.IN_MDM, "", 10)).isEmpty();
        assertThat(repository.page(TENANT_ID, List.of(NORTHWIND), Set.of(), "", 10)).isEmpty();
        assertThat(repository.count(TENANT_ID, List.of(NORTHWIND), Set.of())).isZero();
    }

    private static List<Machine> everyCombinationOfFacts() {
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
                        machines.add(machine("m" + index++, NORTHWIND, TENANT_ID, encryption));
                        Machine mac = machine("mac" + index, NORTHWIND, TENANT_ID, encryption);
                        mac.setOsType(OsType.MAC_OS);
                        machines.add(mac);
                    }
                }
            }
        }
        Machine pendingEnrollment = machine("pending-enrollment", NORTHWIND, TENANT_ID, encrypted());
        pendingEnrollment.getMdmEnrollment().setState(DeviceMdmEnrollmentState.PENDING);
        Machine archived = machine("archived", NORTHWIND, TENANT_ID, encrypted());
        archived.setStatus(DeviceStatus.ARCHIVED);
        Machine wiped = machine("wiped", NORTHWIND, TENANT_ID, encrypted());
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());
        Machine unknownOs = machine("unknown-os", NORTHWIND, TENANT_ID, encrypted());
        unknownOs.setOsType(null);
        Machine noDiskEncryption = machine("no-disk-encryption", NORTHWIND, TENANT_ID, null);
        machines.addAll(List.of(pendingEnrollment, archived, wiped, unknownOs, noDiskEncryption));
        return machines;
    }

    private static DeviceDiskEncryption encrypted() {
        return DeviceDiskEncryption.builder().required(true)
                .conversionStatus(BitLockerConversionStatus.FULLY_ENCRYPTED).recoveryKeyStored(true).build();
    }

    private static DeviceDiskEncryption pending() {
        return DeviceDiskEncryption.builder().required(true).build();
    }

    private static Machine machine(String id, String organizationId, String tenantId, DeviceDiskEncryption encryption) {
        Machine machine = new Machine();
        machine.setMachineId(ID_PREFIX + id);
        machine.setTenantId(tenantId);
        machine.setOrganizationId(organizationId);
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(DeviceStatus.ONLINE);
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment();
        enrollment.setState(DeviceMdmEnrollmentState.MANAGED);
        machine.setMdmEnrollment(enrollment);
        machine.setDiskEncryption(encryption);
        return machine;
    }
}
