package com.openframe.api.security;

import com.openframe.api.exception.UserNotFoundException;
import com.openframe.data.document.user.User;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static com.openframe.api.security.AccessBeanFixtures.CALLER;
import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

class UserAccessTest {

    private final RelayIdCodec codec = new RelayIdCodec();
    private final UserAccessService userAccessService = mock(UserAccessService.class);
    private final UserAccess access = new UserAccess(codec, accessCheck(), userAccessService);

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

    @Test
    void canChange_peopleManager_personOfAnotherTenant_notFound() {
        when(userAccessService.requirePerson("u-elsewhere")).thenThrow(new UserNotFoundException("u-elsewhere"));

        assertThatThrownBy(() -> access.canChange(codec.encode(NodeType.USER, "u-elsewhere"),
                person(Permissions.USERS_AND_ROLES_MANAGE))).isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void canChange_peopleManager_personOfThisTenant_allowed_selfWithoutALookup() {
        when(userAccessService.requirePerson("u-2")).thenReturn(new User());

        assertThat(access.canChange("u-2", person(Permissions.USERS_AND_ROLES_MANAGE))).isTrue();
        assertThat(access.canChange(CALLER, person())).isTrue();
        assertThat(access.canChange("u-2", person())).isFalse();
        verify(userAccessService).requirePerson("u-2");
        verifyNoMoreInteractions(userAccessService);
    }
}
