package com.openframe.api.dataloader;

import com.openframe.api.service.device.MachinePackageManagerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PackageManagerInstallingDataLoaderTest {

    @Mock private MachinePackageManagerService machinePackageManagerService;

    @InjectMocks private PackageManagerInstallingDataLoader loader;

    @Test
    void load_installingAndNotInstallingExecutions_flagsMirrorTheKeysInOrder() throws Exception {
        // setup
        List<String> executionIds = List.of("execution-1", "execution-2", "execution-3");
        when(machinePackageManagerService.installingAmong(executionIds))
                .thenReturn(Set.of("execution-1", "execution-3"));

        // execution
        List<Boolean> installing = loader.load(executionIds).toCompletableFuture().get();

        // verifications
        assertThat(installing).containsExactly(true, false, true);
    }

    @Test
    void load_nothingInstalling_allFalse() throws Exception {
        // setup
        List<String> executionIds = List.of("execution-1");
        when(machinePackageManagerService.installingAmong(executionIds)).thenReturn(Set.of());

        // execution
        List<Boolean> installing = loader.load(executionIds).toCompletableFuture().get();

        // verifications
        assertThat(installing).containsExactly(false);
    }
}
