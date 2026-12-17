package com.openframe.api.security;

import com.openframe.data.document.tag.TagEntityType;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

class TagAccessTest {

    private final TagAccess access = new TagAccess(accessCheck());

    @ParameterizedTest
    @CsvSource({"DEVICE,DEVICES_VIEW", "TICKET,TICKETS_VIEW", "KNOWLEDGE_ARTICLE,KNOWLEDGE_BASE_VIEW",
            "SCRIPT,SCRIPT_LIBRARY_VIEW"})
    void canView_needsViewOnTheLabelledArea(TagEntityType type, String permission) {
        assertThat(access.canView(type, person("STAFF", permission))).isTrue();
        assertThat(access.canView(type, person("STAFF", Permissions.BILLING_MANAGE))).isFalse();
    }

    @Test
    void canView_manageCoversViewAndAdminCoversAll() {
        assertThat(access.canView(TagEntityType.TICKET, person(Permissions.TICKETS_MANAGE))).isTrue();
        assertThat(access.canView(TagEntityType.SCRIPT, person("ADMIN"))).isTrue();
    }

    @Test
    void canView_unknownTypeIsAnyStaffButNoDevice() {
        assertThat(access.canView(null, person("STAFF"))).isTrue();
        assertThat(access.canView(null, device())).isFalse();
    }
}
