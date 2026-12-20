package com.openframe.api.security;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static com.openframe.api.security.AccessBeanFixtures.CALLER;
import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApiKeyAccessTest {

    private final ApiKeyRepository repository = mock(ApiKeyRepository.class);
    private final ApiKeyAccess access = new ApiKeyAccess(repository, accessCheck());

    @Test
    void isOwner_theCallersKey_true() {
        when(repository.findByIdAndUserId("key-1", CALLER)).thenReturn(Optional.of(new ApiKey()));

        assertThat(access.isOwner("key-1", person("STAFF"))).isTrue();
    }

    @Test
    void isOwner_someoneElsesOrUnknownKey_false() {
        when(repository.findByIdAndUserId("key-2", CALLER)).thenReturn(Optional.empty());

        assertThat(access.isOwner("key-2", person("STAFF"))).isFalse();
    }

    @Test
    void isOwner_deviceOrNoKey_falseWithoutALookup() {
        assertThat(access.isOwner("key-1", device())).isFalse();
        assertThat(access.isOwner(null, person("STAFF"))).isFalse();
        verifyNoInteractions(repository);
    }

    @Test
    void canUse_ownKeysOnly_manageIncluded() {
        when(repository.findByIdAndUserId("key-1", CALLER)).thenReturn(Optional.of(new ApiKey()));
        when(repository.findByIdAndUserId("key-2", CALLER)).thenReturn(Optional.empty());

        assertThat(access.canUse("key-1", person(Permissions.API_KEYS_VIEW))).isTrue();
        assertThat(access.canUse("key-1", person(Permissions.API_KEYS_MANAGE))).isTrue();
        assertThat(access.canUse("key-2", person(Permissions.API_KEYS_MANAGE))).isFalse();
        assertThat(access.canUse("key-2", person(Permissions.API_KEYS_VIEW))).isFalse();
        assertThat(access.canUse("key-1", person("STAFF"))).isFalse();
    }

    @Test
    void canUse_aRelayIdOfAnotherType_isNoKeyOfTheCaller() {
        String machineId = new RelayIdCodec().encode(NodeType.MACHINE, "m-1");
        when(repository.findByIdAndUserId(machineId, CALLER)).thenReturn(Optional.empty());

        assertThat(access.canUse(machineId, person(Permissions.API_KEYS_VIEW))).isFalse();
    }
}
