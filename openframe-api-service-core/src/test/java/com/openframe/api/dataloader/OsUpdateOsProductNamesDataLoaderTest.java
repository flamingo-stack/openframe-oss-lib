package com.openframe.api.dataloader;

import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateOsProductNamesDataLoaderTest {

    @Mock private OsUpdateService osUpdateService;

    @InjectMocks private OsUpdateOsProductNamesDataLoader dataLoader;

    @Test
    void load_severalUpdates_namesInTheOrderOfTheKeysAndNoneForAnUpdateWithoutThem() {
        // setup
        List<String> osUpdateIds = List.of("id-2", "unknown", "id-1");
        when(osUpdateService.findOsProductNames(osUpdateIds, OsUpdateDeviceScope.EVERY_DEVICE)).thenReturn(Map.of(
                "id-1", List.of("Windows 11 Pro"), "id-2", List.of("Windows 11 Enterprise Evaluation")));

        // execution
        CompletionStage<List<List<String>>> loaded = dataLoader.load(List.of(
                key("id-2", OsUpdateDeviceScope.EVERY_DEVICE), key("unknown", OsUpdateDeviceScope.EVERY_DEVICE),
                key("id-1", OsUpdateDeviceScope.EVERY_DEVICE)));

        // verifications
        assertThat(loaded).isCompletedWithValue(List.of(
                List.of("Windows 11 Enterprise Evaluation"), List.of(), List.of("Windows 11 Pro")));
    }

    @Test
    void load_keysOfTwoDeviceScopes_onceLoadedPerScope() {
        // setup
        OsUpdateDeviceScope organizationDevices = new OsUpdateDeviceScope(List.of("org-1"));
        when(osUpdateService.findOsProductNames(List.of("id-1"), OsUpdateDeviceScope.EVERY_DEVICE))
                .thenReturn(Map.of("id-1", List.of("Windows 11 Enterprise Evaluation", "Windows 11 Pro")));
        when(osUpdateService.findOsProductNames(List.of("id-1"), organizationDevices))
                .thenReturn(Map.of("id-1", List.of("Windows 11 Pro")));

        // execution
        CompletionStage<List<List<String>>> loaded =
                dataLoader.load(List.of(key("id-1", organizationDevices), key("id-1", OsUpdateDeviceScope.EVERY_DEVICE)));

        // verifications
        assertThat(loaded).isCompletedWithValue(List.of(
                List.of("Windows 11 Pro"), List.of("Windows 11 Enterprise Evaluation", "Windows 11 Pro")));
    }

    private static OsUpdateDeviceCountsKey key(String osUpdateId, OsUpdateDeviceScope osUpdateDeviceScope) {
        return OsUpdateDeviceCountsKey.builder().osUpdateId(osUpdateId).osUpdateDeviceScope(osUpdateDeviceScope).build();
    }
}
