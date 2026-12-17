package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;

import static com.openframe.api.security.AccessBeanFixtures.CALLER;
import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

class UserAccessTest {

    private final RelayIdCodec codec = new RelayIdCodec();
    private final UserAccess access = new UserAccess(codec, accessCheck());

    @Test
    void isSelf_relayOrRawIdOfTheCaller_true() {
        assertThat(access.isSelf(codec.encode(NodeType.USER, CALLER), person())).isTrue();
        assertThat(access.isSelf(CALLER, person())).isTrue();
    }

    @Test
    void isSelf_someoneElseADeviceOrNoId_false() {
        assertThat(access.isSelf("user-2", person())).isFalse();
        assertThat(access.isSelf(CALLER, device())).isFalse();
        assertThat(access.isSelf(null, person())).isFalse();
    }

    @Test
    void isSelf_relayIdOfAnotherType_falseWithoutThrowing() {
        assertThat(access.isSelf(codec.encode(NodeType.MACHINE, CALLER), person())).isFalse();
        assertThat(access.isSelf(codec.encode(NodeType.USER, ""), person())).isFalse();
    }

    @Test
    void canChange_manageOrSelf() {
        assertThat(access.canChange("user-2", person(Permissions.USERS_AND_ROLES_MANAGE))).isTrue();
        assertThat(access.canChange("user-2", person("ADMIN"))).isTrue();
        assertThat(access.canChange(CALLER, person(Permissions.USERS_AND_ROLES_VIEW))).isTrue();
        assertThat(access.canChange("user-2", person(Permissions.USERS_AND_ROLES_VIEW))).isFalse();
        assertThat(access.canChange(codec.encode(NodeType.TICKET, "t-1"), person())).isFalse();
    }
}
