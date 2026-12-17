package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MdmUserDataFetcherTest {

    private static final String USER_ID = "user-1";

    @Mock
    private DgsDataFetchingEnvironment dfe;

    @Mock
    private DataLoader<String, UserResponse> loader;

    private final MdmUserDataFetcher dataFetcher = new MdmUserDataFetcher();
    private final UserResponse user = UserResponse.builder().id(USER_ID).build();

    @Test
    void lockRequestedByUser_technicianWhoSentTheLock_resolvedByTheLoader() throws Exception {
        // setup
        doReturn(LockResponse.builder().requestedBy(USER_ID).build()).when(dfe).getSource();
        givenTheUserLoader();
        when(loader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(user));

        // execution
        UserResponse resolved = dataFetcher.lockRequestedByUser(dfe).get();

        // verifications
        assertThat(resolved).isSameAs(user);
    }

    @Test
    void wipeRequestedByUser_technicianWhoSentTheWipe_resolvedByTheLoader() throws Exception {
        // setup
        doReturn(WipeResponse.builder().requestedBy(USER_ID).build()).when(dfe).getSource();
        givenTheUserLoader();
        when(loader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(user));

        // execution
        UserResponse resolved = dataFetcher.wipeRequestedByUser(dfe).get();

        // verifications
        assertThat(resolved).isSameAs(user);
    }

    @Test
    void profileCreatedByUser_userWhoAddedTheProfile_resolvedByTheLoader() throws Exception {
        // setup
        Profile profile = new Profile("profile-1", "Block USB", "<SyncML/>", List.of(), USER_ID, Instant.EPOCH,
                null, 0, 0, 0, 0);
        doReturn(profile).when(dfe).getSource();
        givenTheUserLoader();
        when(loader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(user));

        // execution
        UserResponse resolved = dataFetcher.profileCreatedByUser(dfe).get();

        // verifications
        assertThat(resolved).isSameAs(user);
    }

    @Test
    void diskEncryptionUpdatedByUser_userWhoLastSavedIt_resolvedByTheLoader() throws Exception {
        // setup
        doReturn(WindowsDiskEncryption.builder().updatedBy(USER_ID).build()).when(dfe).getSource();
        givenTheUserLoader();
        when(loader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(user));

        // execution
        UserResponse resolved = dataFetcher.diskEncryptionUpdatedByUser(dfe).get();

        // verifications
        assertThat(resolved).isSameAs(user);
    }

    @Test
    void diskEncryptionUpdatedByUser_neverSaved_nullWithoutTheLoader() throws Exception {
        // setup
        doReturn(WindowsDiskEncryption.builder().build()).when(dfe).getSource();

        // execution
        UserResponse resolved = dataFetcher.diskEncryptionUpdatedByUser(dfe).get();

        // verifications
        assertThat(resolved).isNull();
        verify(dfe, never()).getDataLoader("userDataLoader");
    }

    @Test
    void lockRequestedByUser_userGone_null() throws Exception {
        // setup
        doReturn(LockResponse.builder().requestedBy(USER_ID).build()).when(dfe).getSource();
        givenTheUserLoader();
        when(loader.load(USER_ID)).thenReturn(CompletableFuture.completedFuture(null));

        // execution
        UserResponse resolved = dataFetcher.lockRequestedByUser(dfe).get();

        // verifications
        assertThat(resolved).isNull();
    }

    private void givenTheUserLoader() {
        doReturn(loader).when(dfe).getDataLoader("userDataLoader");
    }
}
