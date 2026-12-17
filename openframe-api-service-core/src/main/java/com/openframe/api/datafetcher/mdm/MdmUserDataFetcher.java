package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.concurrent.CompletableFuture;

/** Resolves the recorded actor for MDM history fields, if a user is available. */
@ConditionalOnProperty(prefix = WindowsMdmProfilesFlag.PREFIX, name = WindowsMdmProfilesFlag.KEY, havingValue = "true")
@DgsComponent
public class MdmUserDataFetcher {

    private static final String USER_DATA_LOADER = "userDataLoader";
    private static final String DEVICE_LOCK_TYPE = "DeviceLock";
    private static final String DEVICE_WIPE_TYPE = "DeviceWipe";
    private static final String MDM_PROFILE_TYPE = "MdmProfile";
    private static final String WINDOWS_DISK_ENCRYPTION_TYPE = "WindowsDiskEncryption";
    private static final String REQUESTED_BY_USER_FIELD = "requestedByUser";
    private static final String CREATED_BY_USER_FIELD = "createdByUser";
    private static final String UPDATED_BY_USER_FIELD = "updatedByUser";

    @DgsData(parentType = DEVICE_LOCK_TYPE, field = REQUESTED_BY_USER_FIELD)
    public CompletableFuture<UserResponse> lockRequestedByUser(DgsDataFetchingEnvironment dfe) {
        LockResponse lock = dfe.getSource();
        return userOf(dfe, lock.getRequestedBy());
    }

    @DgsData(parentType = DEVICE_WIPE_TYPE, field = REQUESTED_BY_USER_FIELD)
    public CompletableFuture<UserResponse> wipeRequestedByUser(DgsDataFetchingEnvironment dfe) {
        WipeResponse wipe = dfe.getSource();
        return userOf(dfe, wipe.getRequestedBy());
    }

    @DgsData(parentType = MDM_PROFILE_TYPE, field = CREATED_BY_USER_FIELD)
    public CompletableFuture<UserResponse> profileCreatedByUser(DgsDataFetchingEnvironment dfe) {
        Profile profile = dfe.getSource();
        return userOf(dfe, profile.createdBy());
    }

    @DgsData(parentType = WINDOWS_DISK_ENCRYPTION_TYPE, field = UPDATED_BY_USER_FIELD)
    public CompletableFuture<UserResponse> diskEncryptionUpdatedByUser(DgsDataFetchingEnvironment dfe) {
        WindowsDiskEncryption diskEncryption = dfe.getSource();
        return userOf(dfe, diskEncryption.getUpdatedBy());
    }

    private static CompletableFuture<UserResponse> userOf(DgsDataFetchingEnvironment dfe, String userId) {
        if (userId == null) {
            return CompletableFuture.completedFuture(null);
        }
        DataLoader<String, UserResponse> loader = dfe.getDataLoader(USER_DATA_LOADER);
        return loader.load(userId);
    }
}
