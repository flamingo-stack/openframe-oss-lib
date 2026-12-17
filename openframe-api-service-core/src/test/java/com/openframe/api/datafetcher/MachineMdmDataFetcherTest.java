package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.mdm.MachineMdmDataFetcher;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.DiskEncryptionResponse;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.service.mdm.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.device.Machine;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.execution.DataFetcherResult;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachineMdmDataFetcherTest {

    private static final AuthPrincipal TECHNICIAN = AuthPrincipal.builder().id("technician")
            .tenantId("tenant").actorType(ActorType.ADMIN).build();

    @Mock private DeviceMdmService deviceMdmService;
    @Mock private WindowsMdmProfileDashboardService profileDashboard;
    @Mock private DgsDataFetchingEnvironment dfe;
    @InjectMocks private MachineMdmDataFetcher dataFetcher;

    @Test
    void mdm_returnsTheMdmOfTheMachineBeingResolved() {
        // setup
        Machine machine = new Machine();
        DeviceMdmResponse mdm = new DeviceMdmResponse();
        when(dfe.getSource()).thenReturn(machine);
        when(deviceMdmService.isMdmPlatform(machine)).thenReturn(true);
        when(deviceMdmService.mdmOf(machine)).thenReturn(mdm);

        // execution
        DataFetcherResult<DeviceMdmResponse> result = dataFetcher.mdm(dfe, TECHNICIAN);

        // verifications
        assertThat(result.getData()).isSameAs(mdm);
        assertThat((Machine) result.getLocalContext()).isSameAs(machine);
    }

    @Test
    void mdm_deviceThatIsNotAnMdmPlatform_isAbsentWithoutBuildingIt() {
        // setup
        Machine machine = new Machine();
        when(dfe.getSource()).thenReturn(machine);
        when(deviceMdmService.isMdmPlatform(machine)).thenReturn(false);

        // execution
        DataFetcherResult<DeviceMdmResponse> result = dataFetcher.mdm(dfe, TECHNICIAN);

        // verifications
        assertThat(result).isNull();
        verify(deviceMdmService, never()).mdmOf(machine);
    }

    @Test
    void profiles_readsTheProfilesOfTheMachineTheMdmBelongsTo() {
        // setup
        Machine machine = new Machine();
        DeviceProfile profile = new DeviceProfile("profile-1", "pc-1", "Camera off", null, null, null);
        when(dfe.getLocalContext()).thenReturn(machine);
        when(profileDashboard.findWindowsDeviceProfiles(machine, TECHNICIAN)).thenReturn(List.of(profile));

        // execution / verifications
        assertThat(dataFetcher.profiles(dfe, TECHNICIAN)).containsExactly(profile);
    }

    @Test
    void mdm_agentCaller_isRefusedBeforeReadingTheMachine() {
        // setup
        AuthPrincipal agent = AuthPrincipal.builder().id("pc-1").tenantId("tenant").actorType(ActorType.AGENT).build();

        // execution / verifications
        assertThatThrownBy(() -> dataFetcher.mdm(dfe, agent)).isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(deviceMdmService);
    }

    @Test
    void recoveryKeyLastViewedBy_namesTheTechnicianWhoViewedIt() {
        // setup
        DiskEncryptionResponse encryption = DiskEncryptionResponse.builder()
                .recoveryKeyLastViewedByUserId("technician").build();
        DataLoader<String, UserResponse> users = userLoader();
        UserResponse technician = UserResponse.builder().id("technician").firstName("Kai").lastName("Novak")
                .email("kai@example.com").build();
        when(dfe.getSource()).thenReturn(encryption);
        when(dfe.<String, UserResponse>getDataLoader("userDataLoader")).thenReturn(users);
        when(users.load("technician")).thenReturn(CompletableFuture.completedFuture(technician));

        // execution / verifications
        assertThat(dataFetcher.recoveryKeyLastViewedBy(dfe).join()).isEqualTo("Kai Novak");
    }

    @Test
    void recoveryKeyLastViewedBy_technicianWithoutAName_isTheirEmail() {
        // setup
        DiskEncryptionResponse encryption = DiskEncryptionResponse.builder()
                .recoveryKeyLastViewedByUserId("technician").build();
        DataLoader<String, UserResponse> users = userLoader();
        UserResponse technician = UserResponse.builder().id("technician").email("kai@example.com").build();
        when(dfe.getSource()).thenReturn(encryption);
        when(dfe.<String, UserResponse>getDataLoader("userDataLoader")).thenReturn(users);
        when(users.load("technician")).thenReturn(CompletableFuture.completedFuture(technician));

        // execution / verifications
        assertThat(dataFetcher.recoveryKeyLastViewedBy(dfe).join()).isEqualTo("kai@example.com");
    }

    @Test
    void recoveryKeyLastViewedBy_deletedTechnician_isNull() {
        // setup
        DiskEncryptionResponse encryption = DiskEncryptionResponse.builder()
                .recoveryKeyLastViewedByUserId("technician").build();
        DataLoader<String, UserResponse> users = userLoader();
        when(dfe.getSource()).thenReturn(encryption);
        when(dfe.<String, UserResponse>getDataLoader("userDataLoader")).thenReturn(users);
        when(users.load("technician")).thenReturn(CompletableFuture.completedFuture(null));

        // execution / verifications
        assertThat(dataFetcher.recoveryKeyLastViewedBy(dfe).join()).isNull();
    }

    @Test
    void recoveryKeyLastViewedBy_neverViewed_isNullWithoutLoadingUsers() {
        // setup
        when(dfe.getSource()).thenReturn(DiskEncryptionResponse.builder().build());

        // execution / verifications
        assertThat(dataFetcher.recoveryKeyLastViewedBy(dfe).join()).isNull();
        verify(dfe, never()).getDataLoader("userDataLoader");
    }

    @SuppressWarnings("unchecked")
    private static DataLoader<String, UserResponse> userLoader() {
        return mock(DataLoader.class);
    }
}
