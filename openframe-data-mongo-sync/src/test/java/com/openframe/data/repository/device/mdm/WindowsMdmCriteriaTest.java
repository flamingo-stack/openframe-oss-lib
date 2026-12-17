package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WindowsMdmCriteriaTest {

    @Test
    void inMdm_theSameRuleAsAQueryOfTheTenant() {
        // execution
        Document query = WindowsMdmCriteria.inMdm("tenant-1").getCriteriaObject();

        // verifications
        assertThat(query.get("tenantId")).isEqualTo("tenant-1");
        assertThat(query.get("osType")).isEqualTo("WINDOWS");
        assertThat(query.get("status", Document.class).get("$in"))
                .isEqualTo(WindowsDiskEncryptionHosts.IN_ORGANIZATION.stream().map(Enum::name).toList());
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
    }

    @Test
    void inMdm_withoutATenant_theSameRuleForEveryTenant() {
        // execution
        Document query = WindowsMdmCriteria.inMdm().getCriteriaObject();

        // verifications
        assertThat(query).doesNotContainKey("tenantId");
        assertThat(query.get("osType")).isEqualTo("WINDOWS");
        assertThat(query.get("mdmEnrollment.state")).isEqualTo("MANAGED");
        assertThat(query.get("wipe.state", Document.class).get("$ne")).isEqualTo("WIPED");
    }

    @Test
    void diskEncryptionIn_notManaged_refused() {
        assertThatThrownBy(() -> WindowsMdmCriteria.diskEncryptionIn(DiskEncryptionState.NOT_MANAGED))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
