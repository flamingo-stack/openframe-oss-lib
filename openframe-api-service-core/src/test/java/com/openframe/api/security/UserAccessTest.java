package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;

import static com.openframe.api.security.AccessBeanFixtures.CALLER;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

class UserAccessTest {

    private final RelayIdCodec codec = new RelayIdCodec();
    private final UserAccess access = new UserAccess(codec);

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
}
