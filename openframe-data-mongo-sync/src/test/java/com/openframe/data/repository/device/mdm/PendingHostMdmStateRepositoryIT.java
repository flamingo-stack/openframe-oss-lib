package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.document.device.mdm.PendingHostMdmState;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class PendingHostMdmStateRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-pending-mdm-it";
    private static final String OTHER_TENANT_ID = "tenant-pending-mdm-it-other";
    private static final long HOST_ID = 31L;
    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Autowired
    private MongoTemplate mongoTemplate;

    private PendingHostMdmStateRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PendingHostMdmStateRepository(mongoTemplate);
        mongoTemplate.remove(new Query(), PendingHostMdmState.class);
    }

    @Test
    void keep_bothTablesOfOneHost_keepsOneStateWithBoth() {
        // execution
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(NOW, "Fleet"));
        repository.keepDiskEncryption(TENANT_ID, HOST_ID, diskEncryptionAt(EARLIER));

        // verifications
        List<PendingHostMdmState> pending = repository.findPending(TENANT_ID, 10);
        assertThat(pending).singleElement().satisfies(state -> {
            assertThat(state.getFleetHostId()).isEqualTo(HOST_ID);
            assertThat(state.getHostMdm().getMdmName()).isEqualTo("Fleet");
            assertThat(state.getDiskEncryption().isRequired()).isTrue();
        });
        assertThat(repository.findPending(OTHER_TENANT_ID, 10)).isEmpty();
    }

    @Test
    void keepHostMdm_olderRowAfterANewerOne_keepsTheNewer() {
        // setup
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(NOW, "Fleet"));

        // execution
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(EARLIER, "Microsoft Intune"));

        // verifications
        assertThat(repository.findPending(TENANT_ID, 10))
                .singleElement()
                .satisfies(state -> assertThat(state.getHostMdm().getMdmName()).isEqualTo("Fleet"));
    }

    @Test
    void removeApplied_newerRowKeptAfterTheRead_staysPending() {
        // setup
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(EARLIER, "Fleet"));
        PendingHostMdmState read = repository.findPending(TENANT_ID, 10).getFirst();
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(NOW, "Fleet"));

        // execution
        repository.removeApplied(read);

        // verifications
        assertThat(repository.findPending(TENANT_ID, 10)).hasSize(1);
    }

    @Test
    void removeApplied_unchangedState_isRemoved() {
        // setup
        repository.keepHostMdm(TENANT_ID, HOST_ID, hostMdmAt(NOW, "Fleet"));
        PendingHostMdmState read = repository.findPending(TENANT_ID, 10).getFirst();

        // execution
        repository.removeApplied(read);

        // verifications
        assertThat(repository.findPending(TENANT_ID, 10)).isEmpty();
    }

    private static HostMdmFacts hostMdmAt(Instant updatedAt, String mdmName) {
        return HostMdmFacts.builder().enrolled(true).mdmName(mdmName).fleetUpdatedAt(updatedAt).build();
    }

    private static HostDiskEncryptionFacts diskEncryptionAt(Instant updatedAt) {
        return HostDiskEncryptionFacts.builder().required(true).fleetUpdatedAt(updatedAt).build();
    }
}
