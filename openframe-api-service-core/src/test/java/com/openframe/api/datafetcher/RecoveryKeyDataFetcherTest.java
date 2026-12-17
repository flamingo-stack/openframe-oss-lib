package com.openframe.api.datafetcher;

import com.openframe.api.datafetcher.mdm.RecoveryKeyDataFetcher;
import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.service.mdm.RecoveryKeyService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecoveryKeyDataFetcherTest {

    private static final String MACHINE_ID = "machine-1";

    @Mock private RecoveryKeyService recoveryKeyService;

    @InjectMocks
    private RecoveryKeyDataFetcher dataFetcher;

    @Test
    void revealRecoveryKey_technician_returnsTheKey() {
        // setup
        RecoveryKey key = RecoveryKey.builder().machineId(MACHINE_ID).build();
        AuthPrincipal technician = AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();
        when(recoveryKeyService.revealRecoveryKey(MACHINE_ID, "user-1")).thenReturn(key);

        // execution / verifications
        assertThat(dataFetcher.revealRecoveryKey(MACHINE_ID, technician)).isSameAs(key);
    }

    @Test
    void revealRecoveryKey_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.revealRecoveryKey(MACHINE_ID, agent)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(recoveryKeyService);
    }

    @Test
    void revealRecoveryKey_noPrincipal_rejected() {
        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.revealRecoveryKey(MACHINE_ID, null)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(recoveryKeyService);
    }
}
