package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;

class MdmCriteriaTest {

    @Test
    void windowsInMdm_onlyTheTenantsWindowsPcs() {
        // execution
        Document query = MdmCriteria.windowsInMdm("tenant-1").getCriteriaObject();

        // verifications
        assertThat(query.get("tenantId")).isEqualTo("tenant-1");
        assertThat(query.get("osType")).isEqualTo("WINDOWS");
        assertThat(query.get("status", Document.class).get("$in"))
                .isEqualTo(WindowsDiskEncryptionHosts.IN_ORGANIZATION.stream().map(Enum::name).toList());
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
    }

    @Test
    void inMdm_pcsAndMacsOfEveryTenant() {
        // execution
        Document query = MdmCriteria.inMdm().getCriteriaObject();

        // verifications
        assertThat(query).doesNotContainKey("tenantId");
        assertThat(query.get("osType", Document.class).get("$in")).asInstanceOf(LIST)
                .containsExactlyInAnyOrder("WINDOWS", "MAC_OS");
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
    }

    @Test
    void inDiskEncryption_onlyStatesInMdm_oneMdmConditionForAllOfThem() {
        // execution
        Document query = MdmCriteria.inDiskEncryption(List.of(DiskEncryptionState.ENCRYPTED,
                DiskEncryptionState.FAILED)).getCriteriaObject();

        // verifications
        List<?> all = query.get("$and", List.class);
        assertThat(all).hasSize(2);
        assertThat(((Document) all.get(0)).get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(((Document) all.get(1)).get("$or", List.class)).hasSize(2);
    }

    @Test
    void inDiskEncryption_notManaged_everyDeviceOutsideMdm() {
        // execution
        Document query = MdmCriteria.inDiskEncryption(List.of(DiskEncryptionState.NOT_MANAGED)).getCriteriaObject();

        // verifications
        List<?> none = query.get("$nor", List.class);
        assertThat(none).hasSize(1);
        assertThat(((Document) none.getFirst()).get("mdmEnrollment.state")).isEqualTo("MANAGED");
    }

    @Test
    void inDiskEncryption_notManagedAndAStateInMdm_either() {
        // execution
        Document query = MdmCriteria.inDiskEncryption(List.of(DiskEncryptionState.NOT_MANAGED,
                DiskEncryptionState.PENDING)).getCriteriaObject();

        // verifications
        List<?> either = query.get("$or", List.class);
        assertThat(either).hasSize(2);
        assertThat((Document) either.get(0)).containsKey("$and");
        assertThat((Document) either.get(1)).containsKey("$nor");
    }
}
