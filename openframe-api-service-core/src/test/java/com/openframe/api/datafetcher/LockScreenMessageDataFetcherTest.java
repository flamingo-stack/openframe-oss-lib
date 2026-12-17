package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.LockScreenMessageDataFetcher;
import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.LockScreenMessageService;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LockScreenMessageDataFetcherTest {

    private static final String USER_ID = "user-1";
    private static final String ORGANIZATION_ID = "org-northwind";
    private static final String MESSAGE = "Call IT on +1 555 0142";

    @Mock private LockScreenMessageService lockScreenMessageService;
    @Mock private DgsDataFetchingEnvironment dfe;
    @Mock private DataLoader<String, UserResponse> userLoader;

    @InjectMocks
    private LockScreenMessageDataFetcher dataFetcher;

    @Test
    void organizationLockScreenMessage_returnsTheOrganizationsMessage() {
        // setup
        OrganizationLockScreenMessage message = OrganizationLockScreenMessage.builder()
                .organizationId(ORGANIZATION_ID).build();
        when(lockScreenMessageService.getLockScreenMessage(ORGANIZATION_ID)).thenReturn(message);

        // execution / verifications
        assertThat(dataFetcher.organizationLockScreenMessage(ORGANIZATION_ID)).isSameAs(message);
    }

    @Test
    void setOrganizationLockScreenMessage_passesTheMessageAndUser() {
        // setup
        OrganizationLockScreenMessage saved = OrganizationLockScreenMessage.builder().message(MESSAGE).build();
        AuthPrincipal technician = AuthPrincipal.builder().id(USER_ID).actorType(ActorType.ADMIN).build();
        when(lockScreenMessageService.setLockScreenMessage(ORGANIZATION_ID, MESSAGE, USER_ID)).thenReturn(saved);

        // execution
        OrganizationLockScreenMessage result = dataFetcher.setOrganizationLockScreenMessage(ORGANIZATION_ID, MESSAGE,
                technician);

        // verifications
        assertThat(result).isSameAs(saved);
    }

    @Test
    void setOrganizationLockScreenMessage_agent_rejected() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("machine-2").actorType(ActorType.AGENT).build();

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.setOrganizationLockScreenMessage(ORGANIZATION_ID, MESSAGE, agent))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(lockScreenMessageService);
    }

    @Test
    void updatedByUser_loadsTheUserWhoSetIt() {
        // setup
        UserResponse user = new UserResponse();
        when(dfe.getSource()).thenReturn(OrganizationLockScreenMessage.builder().updatedBy(USER_ID).build());
        when(dfe.<String, UserResponse>getDataLoader("userDataLoader")).thenReturn(userLoader);
        when(userLoader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(user));

        // execution
        UserResponse result = dataFetcher.updatedByUser(dfe).join();

        // verifications
        assertThat(result).isSameAs(user);
    }

    @Test
    void updatedByUser_neverSet_isNullWithoutLoading() {
        // setup
        when(dfe.getSource()).thenReturn(OrganizationLockScreenMessage.builder().build());

        // execution
        UserResponse result = dataFetcher.updatedByUser(dfe).join();

        // verifications
        assertThat(result).isNull();
        verifyNoInteractions(userLoader);
    }
}
