package com.openframe.api.security;

import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;

import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TagAccessTest {

    private static final String TAG_ID = "tag-1";

    private final TagRepository tagRepository = mock(TagRepository.class);
    private final TagAccess access = new TagAccess(accessCheck(), tagRepository, new RelayIdCodec());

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

    @ParameterizedTest
    @CsvSource({"DEVICE,DEVICES_MANAGE", "TICKET,TICKETS_MANAGE", "KNOWLEDGE_ARTICLE,KNOWLEDGE_BASE_MANAGE",
            "SCRIPT,SCRIPT_LIBRARY_MANAGE"})
    void canManage_needsManageOnThePoolsOwnArea(TagEntityType type, String permission) {
        assertThat(access.canManage(type.name(), person("STAFF", permission))).isTrue();
        assertThat(access.canManage(type.name(), person("STAFF", viewOf(permission)))).isFalse();
        assertThat(access.canManage(type.name(), person("STAFF", otherManage(type)))).isFalse();
    }

    @Test
    void canManage_unknownTypeIsLeftToTheOperationForStaffOnly() {
        assertThat(access.canManage("NOT_A_TYPE", person("STAFF"))).isTrue();
        assertThat(access.canManage("NOT_A_TYPE", device())).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"DEVICE,DEVICES_MANAGE", "TICKET,TICKETS_MANAGE", "KNOWLEDGE_ARTICLE,KNOWLEDGE_BASE_MANAGE",
            "SCRIPT,SCRIPT_LIBRARY_MANAGE"})
    void canManageTag_needsManageOnTheAreaOfTheStoredTag(TagEntityType type, String permission) {
        Tag tag = new Tag();
        tag.setId(TAG_ID);
        tag.setEntityType(type);
        when(tagRepository.findById(TAG_ID)).thenReturn(Optional.of(tag));
        String relayId = new RelayIdCodec().encode(NodeType.TAG, TAG_ID);

        assertThat(access.canManageTag(relayId, person("STAFF", permission))).isTrue();
        assertThat(access.canManageTag(TAG_ID, person("STAFF", permission))).isTrue();
        assertThat(access.canManageTag(relayId, person("STAFF", otherManage(type)))).isFalse();
    }

    @Test
    void canManageTag_unknownTagIsLeftToTheOperationForStaffOnly() {
        when(tagRepository.findById(TAG_ID)).thenReturn(Optional.empty());

        assertThat(access.canManageTag(TAG_ID, person("STAFF"))).isTrue();
        assertThat(access.canManageTag(TAG_ID, device())).isFalse();
    }

    private static String viewOf(String managePermission) {
        return managePermission.replace("_MANAGE", "_VIEW");
    }

    /** Manage on some other pool's area: never enough for this pool. */
    private static String otherManage(TagEntityType type) {
        return type == TagEntityType.DEVICE ? Permissions.TICKETS_MANAGE : Permissions.DEVICES_MANAGE;
    }
}
