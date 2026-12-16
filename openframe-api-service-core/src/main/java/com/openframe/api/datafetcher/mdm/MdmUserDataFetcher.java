package com.openframe.api.datafetcher.mdm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import org.dataloader.DataLoader;

import java.util.concurrent.CompletableFuture;

@DgsComponent
public class MdmUserDataFetcher {

    private static final String USER_DATA_LOADER = "userDataLoader";

    @DgsData(parentType = "DeviceLock", field = "requestedByUser")
    public CompletableFuture<UserResponse> lockRequestedByUser(DgsDataFetchingEnvironment dfe) {
        LockResponse lock = dfe.getSource();
        return userOf(dfe, lock.getRequestedBy());
    }

    @DgsData(parentType = "DeviceWipe", field = "requestedByUser")
    public CompletableFuture<UserResponse> wipeRequestedByUser(DgsDataFetchingEnvironment dfe) {
        WipeResponse wipe = dfe.getSource();
        return userOf(dfe, wipe.getRequestedBy());
    }

    @DgsData(parentType = "MdmProfile", field = "createdByUser")
    public CompletableFuture<UserResponse> profileCreatedByUser(DgsDataFetchingEnvironment dfe) {
        Profile profile = dfe.getSource();
        return userOf(dfe, profile.createdBy());
    }

    @DgsData(parentType = "WindowsDiskEncryption", field = "updatedByUser")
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
